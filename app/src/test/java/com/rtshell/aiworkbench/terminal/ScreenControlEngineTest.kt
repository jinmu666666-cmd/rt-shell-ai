package com.rtshell.aiworkbench.terminal

import com.rtshell.aiworkbench.ai.UnifiedAiRouter
import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ApiProtocol
import com.rtshell.aiworkbench.data.Base64FallbackCipher
import com.rtshell.aiworkbench.data.ConfigRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScreenControlEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseScreenAction_parsesPlainAndMarkdownFencedJson() {
        val fenced = """
            Here is the next action:
            ```json
            {
              "thought": "点击设置按钮",
              "action": "TAP",
              "x": 540,
              "y": 1220
            }
            ```
        """.trimIndent()

        val parsed = ScreenControlEngine.parseScreenAction(fenced)
        assertNotNull(parsed)
        assertEquals("tap", parsed!!.action)
        assertEquals("点击设置按钮", parsed.thought)
        assertEquals(540, parsed.x)
        assertEquals(1220, parsed.y)

        val swipeJson = """{"thought":"上滑","action":"swipe","x":500,"y":1600,"x2":500,"y2":400,"durationMs":450}"""
        val swipe = ScreenControlEngine.parseScreenAction(swipeJson)
        assertNotNull(swipe)
        assertEquals("swipe", swipe!!.action)
        assertEquals(400, swipe.y2)
        assertEquals(450, swipe.durationMs)

        assertNull(ScreenControlEngine.parseScreenAction("not json at all"))
    }

    @Test
    fun parseUiHierarchyXml_extractsClickableAndTextNodesWithCenters() {
        val xml = """
            <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <hierarchy rotation="0">
              <node index="0" text="" class="android.widget.FrameLayout" clickable="false" bounds="[0,0][1080,2400]">
                <node index="1" text="打开设置" resource-id="com.demo:id/btn_settings" class="android.widget.Button" clickable="true" bounds="[100,200][300,400]" />
                <node index="2" text="" content-desc="搜索框" class="android.widget.EditText" clickable="true" bounds="[400,100][800,200]" />
                <node index="3" text="" class="android.view.View" clickable="false" bounds="[0,0][100,100]" />
              </node>
            </hierarchy>
        """.trimIndent()

        val summary = ScreenControlEngine.parseUiHierarchyXml(xml)
        assertTrue(summary.contains("Button '打开设置' @(200,300) [clickable]"))
        assertTrue(summary.contains("EditText desc='搜索框' @(600,150) [clickable,editable]"))
        assertFalse(summary.contains("android.view.View"))
    }

    @Test
    fun parseForegroundPackage_andWmSize_extractCorrectValues() {
        val dumpsysActivities = """
            Display #0 (activities from top to bottom):
              * Task{abc #12 type=standard A=10123:com.android.settings}
                topResumedActivity=ActivityRecord{12345 u0 com.android.settings/.Settings t12}
        """.trimIndent()
        assertEquals("com.android.settings", ScreenControlEngine.parseForegroundPackage(dumpsysActivities))

        val dumpsysWindow = """
            mCurrentFocus=Window{9876 u0 com.tencent.mm/com.tencent.mm.ui.LauncherUI}
        """.trimIndent()
        assertEquals("com.tencent.mm", ScreenControlEngine.parseForegroundPackage(dumpsysWindow))

        val wmOutput = "Physical size: 1080x2400\nOverride size: 1440x3200\n"
        assertEquals(1440 to 3200, ScreenControlEngine.parseWmSize(wmOutput))
    }

    @Test
    fun runtimePauseResumeAndStopTransitionsWorkImmediately() {
        val repo = ConfigRepository(tempFolder.newFolder("repo"), Base64FallbackCipher())
        val router = UnifiedAiRouter(repo)
        val engine = ScreenControlEngine(tempFolder.newFolder("work"), router)

        engine.start(goal = "打开系统设置", mode = ScreenControlMode.AUTO_RUN, maxSteps = 5, useVision = false, useUiTree = false)
        assertTrue(engine.state.value.isRunning)
        assertFalse(engine.state.value.isPaused)

        ScreenControlRuntime.togglePause()
        assertTrue(engine.state.value.isPaused)
        assertTrue(engine.state.value.isRunning)

        ScreenControlRuntime.togglePause()
        assertFalse(engine.state.value.isPaused)

        ScreenControlRuntime.requestStop()
        assertFalse(engine.state.value.isRunning)
        assertFalse(engine.state.value.isPaused)
    }

    @Test
    fun observeOnlyNeverExecutesInputCommands() {
        val server = MockWebServer()
        server.start()
        try {
            val aiJson = """{"thought":"看到按钮","action":"tap","x":500,"y":900}"""
            val responseBody = """{"choices":[{"message":{"content":${org.json.JSONObject.quote(aiJson)}}}],"usage":{"prompt_tokens":10,"completion_tokens":8}}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(responseBody))

            val repo = ConfigRepository(tempFolder.newFolder("repo2"), Base64FallbackCipher())
            val providerId = "test-p"
            repo.upsertProvider(
                AiProviderConfig(
                    id = providerId,
                    name = "Test",
                    protocol = ApiProtocol.OPENAI,
                    baseUrl = server.url("/").toString(),
                    keys = listOf(ApiKeyEntry(id = "k1", label = "k1", secret = "sk-test")),
                    activeKeyId = "k1",
                    models = listOf("gpt-4o-mini"),
                    selectedModel = "gpt-4o-mini"
                )
            )
            repo.selectProvider(providerId)

            val engine = ScreenControlEngine(tempFolder.newFolder("work2"), UnifiedAiRouter(repo))
            val executedCommands = mutableListOf<String>()
            engine.commandExecutorOverride = { cmd, _ ->
                executedCommands.add(cmd)
                false
            }

            engine.start(goal = "巡检", mode = ScreenControlMode.OBSERVE_ONLY, maxSteps = 1, stepIntervalMs = 300L, useVision = false, useUiTree = false)
            waitUntilFinished(engine)
            assertTrue("OBSERVE_ONLY must not run input commands", executedCommands.none { it.startsWith("input ") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun stepConfirmModePausesWithPendingActionUntilConfirmed() {
        val server = MockWebServer()
        server.start()
        try {
            val aiJson = """{"thought":"点击确认","action":"tap","x":300,"y":600}"""
            val responseBody = """{"choices":[{"message":{"content":${org.json.JSONObject.quote(aiJson)}}}],"usage":{"prompt_tokens":10,"completion_tokens":8}}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(responseBody))

            val repo = ConfigRepository(tempFolder.newFolder("repo3"), Base64FallbackCipher())
            repo.upsertProvider(
                AiProviderConfig(
                    id = "p3",
                    name = "Test3",
                    protocol = ApiProtocol.OPENAI,
                    baseUrl = server.url("/").toString(),
                    keys = listOf(ApiKeyEntry(id = "k1", label = "k1", secret = "sk-test")),
                    activeKeyId = "k1",
                    models = listOf("gpt-4o-mini"),
                    selectedModel = "gpt-4o-mini"
                )
            )
            repo.selectProvider("p3")

            val engine = ScreenControlEngine(tempFolder.newFolder("work3"), UnifiedAiRouter(repo))
            val executedCommands = mutableListOf<String>()
            engine.commandExecutorOverride = { cmd, _ ->
                executedCommands.add(cmd)
                true
            }

            engine.start(goal = "单步测试", mode = ScreenControlMode.STEP_CONFIRM, maxSteps = 1, stepIntervalMs = 300L, useVision = false, useUiTree = false)

            val deadline = System.currentTimeMillis() + 5000L
            while (System.currentTimeMillis() < deadline && !engine.state.value.waitingStepConfirm) {
                Thread.sleep(50)
            }
            assertTrue(engine.state.value.waitingStepConfirm)
            assertTrue(engine.state.value.isPaused)
            assertNotNull(engine.state.value.pendingAction)
            assertTrue(executedCommands.none { it.startsWith("input ") })

            ScreenControlRuntime.confirmNextStep()
            waitUntilFinished(engine)
            assertTrue(executedCommands.contains("input tap 300 600"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun scopeGuardAutoPausesWhenForegroundIsNotTargetApp() {
        val repo = ConfigRepository(tempFolder.newFolder("repo4"), Base64FallbackCipher())
        val engine = ScreenControlEngine(tempFolder.newFolder("work4"), UnifiedAiRouter(repo))
        val executedCommands = mutableListOf<String>()

        engine.commandOutputOverride = { cmd, _ ->
            executedCommands.add(cmd)
            when {
                cmd.startsWith("wm size") -> true to "Physical size: 1080x2400"
                cmd.startsWith("dumpsys activity") -> true to "mResumedActivity: ActivityRecord{1 u0 com.other.app/.Main t1}"
                else -> true to ""
            }
        }

        engine.start(
            goal = "测试限定前台",
            mode = ScreenControlMode.AUTO_RUN,
            maxSteps = 3,
            stepIntervalMs = 300L,
            useVision = false,
            useUiTree = false,
            targetPackage = "com.target.app",
            targetAppName = "目标软件",
            autoLaunchTarget = false,
            restrictToTargetApp = true
        )

        val deadline = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < deadline && !engine.state.value.isPaused) {
            Thread.sleep(50)
        }

        assertTrue(engine.state.value.isPaused)
        assertTrue(engine.state.value.statusMessage.contains("非目标软件"))
        assertTrue(executedCommands.none { it.startsWith("input ") })
        engine.stop()
    }

    @Test
    fun loopGuardAutoPausesAfterThreeIdenticalActions() {
        val server = MockWebServer()
        server.start()
        try {
            val aiJson = """{"thought":"重复点击","action":"tap","x":250,"y":750}"""
            val responseBody = """{"choices":[{"message":{"content":${org.json.JSONObject.quote(aiJson)}}}],"usage":{"prompt_tokens":10,"completion_tokens":8}}"""
            repeat(4) {
                server.enqueue(MockResponse().setResponseCode(200).setBody(responseBody))
            }

            val repo = ConfigRepository(tempFolder.newFolder("repo5"), Base64FallbackCipher())
            repo.upsertProvider(
                AiProviderConfig(
                    id = "p5",
                    name = "Test5",
                    protocol = ApiProtocol.OPENAI,
                    baseUrl = server.url("/").toString(),
                    keys = listOf(ApiKeyEntry(id = "k1", label = "k1", secret = "sk-test")),
                    activeKeyId = "k1",
                    models = listOf("gpt-4o-mini"),
                    selectedModel = "gpt-4o-mini"
                )
            )
            repo.selectProvider("p5")

            val engine = ScreenControlEngine(tempFolder.newFolder("work5"), UnifiedAiRouter(repo))
            engine.commandOutputOverride = { cmd, _ ->
                when {
                    cmd.startsWith("wm size") -> true to "Physical size: 1080x2400"
                    else -> true to ""
                }
            }

            engine.start(
                goal = "防循环测试",
                mode = ScreenControlMode.AUTO_RUN,
                maxSteps = 5,
                stepIntervalMs = 300L,
                useVision = false,
                useUiTree = false
            )

            val deadline = System.currentTimeMillis() + 8000L
            while (System.currentTimeMillis() < deadline && !engine.state.value.isPaused) {
                Thread.sleep(50)
            }

            assertTrue(engine.state.value.isPaused)
            assertTrue(engine.state.value.statusMessage.contains("连续重复操作"))
            assertTrue(engine.exportReportMarkdown().contains("# RT-Shell 屏幕操控报告"))
            engine.stop()
        } finally {
            server.shutdown()
        }
    }

    private fun waitUntilFinished(engine: ScreenControlEngine, timeoutMs: Long = 5000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && engine.state.value.isRunning) {
            Thread.sleep(50)
        }
    }
}

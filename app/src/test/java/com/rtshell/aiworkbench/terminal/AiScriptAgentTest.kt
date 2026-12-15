package com.rtshell.aiworkbench.terminal

import com.rtshell.aiworkbench.ai.UnifiedAiRouter
import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ApiProtocol
import com.rtshell.aiworkbench.data.Base64FallbackCipher
import com.rtshell.aiworkbench.data.ConfigRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AiScriptAgentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun enforcesScriptWhitelist_runsAuthorizedScript_andRecordsJsonlTrainingData() {
        val server = MockWebServer()
        server.start()
        try {
            // Round 1: AI tries unauthorized script -> rejected cleanly
            val round1 = """{"thought":"尝试未授权脚本","action":"run_script","script":"blocked.sh"}"""
            // Round 2: AI runs authorized script -> executed
            val round2 = """{"thought":"运行已授权脚本","action":"run_script","script":"allowed.sh","params":{"TARGET":"demo"}}"""
            // Round 3: AI finishes
            val round3 = """{"thought":"已拿到输出","action":"finish","final_answer":"已赢下比赛并完成校验"}"""

            listOf(round1, round2, round3).forEach { content ->
                val body = """{"choices":[{"message":{"content":${JSONObject.quote(content)}}}],"usage":{"prompt_tokens":10,"completion_tokens":8}}"""
                server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            }

            val workDir = tempFolder.newFolder("work")
            val scriptsDir = File(workDir, "scripts").apply { mkdirs() }
            val cfgDir = tempFolder.newFolder("cfg")

            val repo = ConfigRepository(cfgDir, Base64FallbackCipher())
            repo.upsertProvider(
                AiProviderConfig(
                    id = "agent-test",
                    name = "Mock",
                    protocol = ApiProtocol.OPENAI,
                    baseUrl = server.url("/").toString(),
                    keys = listOf(ApiKeyEntry("k1", "k1", "sk-test")),
                    activeKeyId = "k1",
                    models = listOf("gpt-4o-mini"),
                    selectedModel = "gpt-4o-mini"
                )
            )
            repo.selectProvider("agent-test")

            val sm = ScriptManager(context = null, scriptsDir = scriptsDir)
            sm.saveScript("blocked.sh", "#!/system/bin/sh\necho SHOULD_NOT_RUN\n")
            sm.saveScript("allowed.sh", "#!/system/bin/sh\necho OK\n")
            repo.setScriptAiAllowed("allowed.sh", true)

            val ranScripts = mutableListOf<String>()
            val agent = AiScriptAgent(
                workDir = workDir,
                scriptManager = sm,
                repo = repo,
                router = UnifiedAiRouter(repo),
                commandRunner = { file, params, _ ->
                    ranScripts.add(file.name)
                    0 to "SCRIPT_OK:${params["TARGET"]}"
                }
            )

            agent.start(goal = "赢下比赛", maxRounds = 5)
            val deadline = System.currentTimeMillis() + 5000L
            while (System.currentTimeMillis() < deadline && agent.state.value.isRunning) {
                Thread.sleep(40)
            }

            assertFalse(agent.state.value.isRunning)
            assertEquals(listOf("allowed.sh"), ranScripts)
            assertEquals(3, agent.state.value.steps.size)
            assertTrue(agent.state.value.steps[0].outputSummary.contains("未开启「允许 AI 调用」"))
            assertTrue(agent.state.value.steps[1].outputSummary.contains("SCRIPT_OK:demo"))
            assertEquals("已赢下比赛并完成校验", agent.state.value.finalSummary)

            val jsonl = repo.exportTrainingJsonl()
            val lines = jsonl.lines().filter { it.isNotBlank() }
            assertEquals(3, lines.size)
            assertEquals("赢下比赛", JSONObject(lines.last()).getJSONObject("meta").getString("goal"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun readWorkDirFileSafe_allowsInsideWorkDirAndBlocksTraversal() {
        val workDir = tempFolder.newFolder("ws_safe")
        val inside = File(workDir, "notes.txt").apply { writeText("hello_safe") }
        val outside = File(tempFolder.root, "secret_outside.txt").apply { writeText("TOP_SECRET") }
        assertTrue(inside.exists() && outside.exists())

        val repo = ConfigRepository(tempFolder.newFolder("cfg_safe"), Base64FallbackCipher())
        val sm = ScriptManager(null, File(workDir, "scripts"))
        val agent = AiScriptAgent(workDir, sm, repo, UnifiedAiRouter(repo))

        assertEquals("hello_safe", agent.readWorkDirFileSafe("notes.txt"))
        val traversalResult = agent.readWorkDirFileSafe("../secret_outside.txt")
        assertTrue(traversalResult.contains("拒绝"))
        assertFalse(traversalResult.contains("TOP_SECRET"))
    }
}

package com.rtshell.aiworkbench.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScriptManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseMetadata_extractsTitleDescAndParams() {
        val script = """
            #!/system/bin/sh
            # @title 性能与温控采样
            # @desc 采样目标进程 CPU 与内存
            # @param PKG_NAME|目标包名|com.example.app
            # @param SECONDS|采样时长(秒)|10
            echo "hello"
        """.trimIndent()

        val (title, desc, params) = ScriptManager.parseMetadata("04_perf_monitor.sh", script)

        assertEquals("性能与温控采样", title)
        assertEquals("采样目标进程 CPU 与内存", desc)
        assertEquals(2, params.size)
        assertEquals(ScriptParamDef("PKG_NAME", "目标包名", "com.example.app"), params[0])
        assertEquals(ScriptParamDef("SECONDS", "采样时长(秒)", "10"), params[1])
    }

    @Test
    fun parseMetadata_fallsBackToFileNameWhenHeadersMissing() {
        val (title, desc, params) = ScriptManager.parseMetadata("plain.sh", "#!/system/bin/sh\necho ok\n")
        assertEquals("plain.sh", title)
        assertEquals("", desc)
        assertTrue(params.isEmpty())
    }

    @Test
    fun scriptCrud_savesReadsRefreshesAndDeletes() {
        val scriptsDir = tempFolder.newFolder("scripts")
        val manager = ScriptManager(context = null, scriptsDir = scriptsDir)

        val content = "#!/system/bin/sh\r\n# @title 测试脚本\r\n# @param FOO|参数|bar\r\necho \$FOO\r\n"
        val savedFile = manager.saveScript("demo_test", content)

        assertTrue(savedFile.exists())
        assertEquals("demo_test.sh", savedFile.name)

        val readBack = manager.readScriptContent("demo_test.sh")
        assertFalse("Saved script should use LF line endings", readBack.contains("\r"))
        assertTrue(readBack.contains("# @title 测试脚本"))

        val list = manager.scripts.value
        assertEquals(1, list.size)
        assertEquals("测试脚本", list[0].title)
        assertEquals(1, list[0].params.size)
        assertFalse(list[0].isBuiltIn)

        assertTrue(manager.chmod777(savedFile))
        assertTrue(manager.deleteScript("demo_test.sh"))
        assertTrue(manager.scripts.value.isEmpty())
    }

    @Test
    fun shellExecutor_injectsProxyAndWorkDirEnvWithoutRawApiKeys() {
        val workDir = tempFolder.newFolder("work")
        val executor = ShellExecutor(workDir)

        assertEquals(ShellMode.ROOT_SU, executor.shellMode.value)
        executor.setShellMode(ShellMode.STANDARD_SH)
        assertEquals(ShellMode.STANDARD_SH, executor.shellMode.value)
        assertNull(executor.lastExitCode.value)

        val env = executor.buildSafeEnvironment(
            envOverrides = mapOf(
                "AI_PROXY_URL" to "http://127.0.0.1:19090",
                "AI_PROXY_PORT" to "19090",
                "AI_ACTIVE_PROVIDER" to "OpenAI",
                "AI_ACTIVE_MODEL" to "gpt-4o-mini",
                "OPENAI_API_KEY" to "sk-should-never-leak",
                "API_KEY" to "raw-secret",
                "SECRET_KEY" to "another-secret"
            ),
            paramValues = mapOf(
                "PKG_NAME" to "com.rtshell.aiworkbench",
                "RAW_KEY" to "should-strip"
            )
        )

        assertEquals("http://127.0.0.1:19090", env["AI_PROXY_URL"])
        assertEquals("19090", env["AI_PROXY_PORT"])
        assertEquals("OpenAI", env["AI_ACTIVE_PROVIDER"])
        assertEquals("gpt-4o-mini", env["AI_ACTIVE_MODEL"])
        assertEquals(workDir.absolutePath, env["WORK_DIR"])
        assertEquals(File(workDir, "scripts").absolutePath, env["SCRIPTS_DIR"])
        assertEquals("com.rtshell.aiworkbench", env["PKG_NAME"])

        assertFalse(env.containsKey("OPENAI_API_KEY"))
        assertFalse(env.containsKey("API_KEY"))
        assertFalse(env.containsKey("SECRET_KEY"))
        assertFalse(env.containsKey("RAW_KEY"))
    }

    @Test
    fun workspaceFileManager_crudAndSortingWork() {
        val root = tempFolder.newFolder("ws")
        val fm = WorkspaceFileManager(root)

        val subDir = fm.createFolder(root, "alpha_dir")
        val fileA = fm.createFile(root, "z_file.txt", "hello")
        val fileB = fm.createFile(subDir, "inner.sh", "echo 1")

        assertTrue(subDir.isDirectory)
        assertEquals("hello", fm.readText(fileA))
        fm.writeText(fileA, "updated")
        assertEquals("updated", fm.readText(fileA))

        val items = fm.listDir(root)
        assertEquals(2, items.size)
        assertTrue(items[0].isDirectory)
        assertEquals("alpha_dir", items[0].name)
        assertFalse(items[1].isDirectory)
        assertEquals("z_file.txt", items[1].name)
        assertTrue(fm.chmod777(fileB))

        assertTrue(fm.delete(subDir))
        assertFalse(subDir.exists())
    }

    @Test
    fun shellExecutor_wrapCommandWithExportsEscapesQuotesAndInjectsProxy() {
        val wrapped = ShellExecutor.wrapCommandWithExports(
            command = "sh \"/data/local/tmp/test.sh\"",
            env = linkedMapOf(
                "AI_PROXY_URL" to "http://127.0.0.1:18080",
                "NOTE" to "it's a test",
                "BAD-KEY" to "ignored"
            )
        )
        assertTrue(wrapped.contains("export AI_PROXY_URL='http://127.0.0.1:18080'"))
        assertTrue(wrapped.contains("export NOTE='it'\\''s a test'"))
        assertFalse(wrapped.contains("BAD-KEY"))
        assertTrue(wrapped.endsWith("sh \"/data/local/tmp/test.sh\""))
    }
}

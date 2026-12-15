package com.rtshell.aiworkbench.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConfigRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun initializesBuiltInPresetsAndTemplates() {
        val dir = tempFolder.newFolder("cfg1")
        val repo = ConfigRepository(dir, Base64FallbackCipher())

        assertEquals(7, repo.providers.value.size)
        val names = repo.providers.value.map { it.name }
        assertTrue(names.contains("OpenAI"))
        assertTrue(names.contains("Anthropic"))
        assertTrue(names.contains("DeepSeek"))
        assertTrue(names.contains("Custom OpenAI Relay"))
        assertTrue(names.contains("Local Ollama"))
        assertTrue(names.contains("Local llama-server"))
        assertTrue(names.contains("Dedicated Local GGUF Slot"))

        assertEquals(5, repo.promptTemplates.value.size)
        val tplNames = repo.promptTemplates.value.map { it.name }
        assertTrue(tplNames.containsAll(listOf("崩溃堆栈分析", "Logcat异常排查", "Shell脚本排错", "安全体检报告", "通用助手")))
        assertEquals(1, repo.sessions.value.size)
    }

    @Test
    fun persistsKeysEncryptedAndSupportsKeyAndModelCrud() {
        val dir = tempFolder.newFolder("cfg2")
        val cipher = Base64FallbackCipher()
        val repo = ConfigRepository(dir, cipher)

        val secret = "sk-test-super-secret-987654"
        repo.addKey("preset-openai", "主Key", secret)
        repo.addKey("preset-openai", "备用Key", "sk-backup-123456")
        repo.selectModel("preset-openai", "gpt-4o")

        val diskText = File(dir, "workbench_config.json").readText()
        assertFalse("Raw secret must not appear on disk", diskText.contains(secret))

        // Reload from disk
        val reloaded = ConfigRepository(dir, cipher)
        val openai = reloaded.providers.value.first { it.id == "preset-openai" }
        assertEquals(2, openai.keys.size)
        assertEquals(secret, openai.keys[0].secret)
        assertEquals("gpt-4o", openai.selectedModel)

        // Delete active key -> switches activeKeyId to remaining key
        val firstKeyId = openai.keys[0].id
        val secondKeyId = openai.keys[1].id
        reloaded.deleteKey("preset-openai", firstKeyId)
        val afterDelete = reloaded.providers.value.first { it.id == "preset-openai" }
        assertEquals(1, afterDelete.keys.size)
        assertEquals(secondKeyId, afterDelete.activeKeyId)
    }

    @Test
    fun backupExportMaskingAndImportPreservesExistingSecrets() {
        val dir = tempFolder.newFolder("cfg3")
        val repo = ConfigRepository(dir, Base64FallbackCipher())
        val realSecret = "sk-prod-1234567890abcdef"
        repo.addKey("preset-deepseek", "DeepSeek主Key", realSecret)

        val maskedJson = repo.exportBackupJson(includeSecrets = false)
        assertFalse(maskedJson.contains(realSecret))
        assertTrue(maskedJson.contains("sk-p****cdef"))

        val fullJson = repo.exportBackupJson(includeSecrets = true)
        assertTrue(fullJson.contains(realSecret))

        // Importing masked backup into same repo should keep existing real secret
        val importRes = repo.importBackupJson(maskedJson)
        assertTrue(importRes.isSuccess)
        val deepseek = repo.providers.value.first { it.id == "preset-deepseek" }
        assertEquals(realSecret, deepseek.keys.first().secret)
    }

    @Test
    fun managesSessionsMessagesAndLogs() {
        val dir = tempFolder.newFolder("cfg4")
        val repo = ConfigRepository(dir, Base64FallbackCipher())

        val s = repo.createSession()
        assertEquals(s.id, repo.activeSessionId.value)
        repo.appendMessage(
            s.id,
            ChatMessage(id = "m1", role = "user", content = "帮我分析这个崩溃日志")
        )
        val updated = repo.sessions.value.first { it.id == s.id }
        assertEquals("帮我分析这个崩溃日志", updated.title)
        assertEquals(1, updated.messages.size)

        repo.recordRequestLog(
            RequestLogEntry(
                id = "log1",
                timestamp = 1000L,
                source = "UI",
                providerName = "OpenAI",
                keyLabel = "主Key",
                model = "gpt-4o-mini",
                protocol = "OPENAI",
                statusCode = 200,
                latencyMs = 320L,
                ttftMs = 110L,
                promptTokens = 12,
                completionTokens = 34
            )
        )
        assertEquals(1, repo.requestLogs.value.size)
        assertEquals("sk-1****7890", SecretMasker.mask("sk-1234567890"))
    }

    @Test
    fun persistsTaskSettingsAndExportsValidJsonlTrainingData() {
        val dir = tempFolder.newFolder("cfg5")
        val repo = ConfigRepository(dir, Base64FallbackCipher())

        assertEquals("赢下比赛", repo.taskSettings.value.defaultGoal)
        assertTrue(repo.taskSettings.value.aiAllowedScripts.isEmpty())

        repo.updateDefaultGoal("拿下十连胜")
        repo.setScriptAiAllowed("01_env_check.sh", true)
        repo.setScriptAiAllowed("02_ai_ask.sh", true)
        repo.setScriptAiAllowed("02_ai_ask.sh", false)

        val reloaded = ConfigRepository(dir, Base64FallbackCipher())
        assertEquals("拿下十连胜", reloaded.taskSettings.value.defaultGoal)
        assertTrue(reloaded.isScriptAiAllowed("01_env_check.sh"))
        assertFalse(reloaded.isScriptAiAllowed("02_ai_ask.sh"))

        reloaded.appendTrainingRecord(
            TrainingRecord(
                id = "tr1",
                taskType = "SCRIPT_AGENT",
                goal = "拿下十连胜",
                inputContext = "当前日志正常",
                aiOutput = "{\"action\":\"finish\"}",
                actionTaken = "finish",
                toolOutput = "ok"
            )
        )
        val jsonl = reloaded.exportTrainingJsonl()
        val lines = jsonl.lines().filter { it.isNotBlank() }
        assertEquals(1, lines.size)
        val parsed = org.json.JSONObject(lines.first())
        assertEquals(3, parsed.getJSONArray("messages").length())
        assertEquals("拿下十连胜", parsed.getJSONObject("meta").getString("goal"))
    }
}

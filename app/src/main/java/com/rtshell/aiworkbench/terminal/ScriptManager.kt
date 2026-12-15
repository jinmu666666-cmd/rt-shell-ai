package com.rtshell.aiworkbench.terminal

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class ScriptManager(
    private val context: Context?,
    private val scriptsDir: File
) {
    private val _scripts = MutableStateFlow<List<ShellScriptItem>>(emptyList())
    val scripts: StateFlow<List<ShellScriptItem>> = _scripts.asStateFlow()

    private val discoveredBuiltIns = mutableSetOf<String>()

    init {
        if (!scriptsDir.exists()) {
            scriptsDir.mkdirs()
        }
    }

    fun syncBuiltInScriptsAndChmod777() {
        if (!scriptsDir.exists()) {
            scriptsDir.mkdirs()
        }
        val assetManager = context?.assets
        if (assetManager != null) {
            val assetFiles = try {
                assetManager.list("scripts")?.filter { it.endsWith(".sh") } ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
            for (name in assetFiles) {
                discoveredBuiltIns.add(name)
                val destFile = File(scriptsDir, name)
                if (!destFile.exists() || destFile.length() == 0L) {
                    try {
                        val content = assetManager.open("scripts/$name").bufferedReader(Charsets.UTF_8).use {
                            it.readText()
                        }
                        val normalized = content.replace("\r\n", "\n")
                        destFile.writeText(normalized, Charsets.UTF_8)
                    } catch (_: Throwable) {
                        // Ignore single asset copy error
                    }
                }
                chmod777(destFile)
            }
        }

        // 释放可选内置工具到 scriptsDir
        if (assetManager != null) {
            try {
                assetManager.list("bin")?.forEach { name ->
                    val dest = File(scriptsDir, name)
                    if (!dest.exists() || dest.length() == 0L) {
                        assetManager.open("bin/$name").use { input ->
                            dest.outputStream().use { out -> input.copyTo(out) }
                        }
                    }
                    chmod777(dest)
                }
            } catch (_: Throwable) { }
        }

        // 释放可选内置数据文件到 workDir/data
        if (assetManager != null) {
            try {
                val dataDir = File(scriptsDir.parentFile ?: scriptsDir, "data")
                if (!dataDir.exists()) dataDir.mkdirs()
                assetManager.list("data")?.forEach { name ->
                    val dest = File(dataDir, name)
                    if (!dest.exists() || dest.length() == 0L) {
                        assetManager.open("data/$name").use { input ->
                            dest.outputStream().use { out -> input.copyTo(out) }
                        }
                    }
                    chmod777(dest)
                }
            } catch (_: Throwable) { }
        }

        scriptsDir.listFiles { file -> file.isFile && file.name.endsWith(".sh") }?.forEach { file ->
            chmod777(file)
        }
        refresh()
    }

    fun refresh() {
        if (!scriptsDir.exists()) {
            _scripts.value = emptyList()
            return
        }
        val items = scriptsDir
            .listFiles { file -> file.isFile && file.name.endsWith(".sh") }
            ?.sortedBy { it.name.lowercase() }
            ?.map { file ->
                val content = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Throwable) {
                    ""
                }
                val (title, description, params) = parseMetadata(file.name, content)
                val isBuiltIn = file.name in DEFAULT_BUILT_IN_NAMES || file.name in discoveredBuiltIns
                ShellScriptItem(
                    fileName = file.name,
                    filePath = file.absolutePath,
                    title = title,
                    description = description,
                    params = params,
                    isBuiltIn = isBuiltIn
                )
            } ?: emptyList()

        _scripts.value = items
    }

    fun readScriptContent(fileName: String): String {
        val safeName = File(fileName).name
        val target = File(scriptsDir, safeName)
        if (!target.exists() || !target.isFile) return ""
        return target.readText(Charsets.UTF_8)
    }

    fun saveScript(fileName: String, content: String): File {
        if (!scriptsDir.exists()) {
            scriptsDir.mkdirs()
        }
        val rawName = File(fileName).name.ifBlank { "custom_script.sh" }
        val finalName = if (rawName.endsWith(".sh")) rawName else "$rawName.sh"
        val target = File(scriptsDir, finalName)
        val normalized = content.replace("\r\n", "\n")
        target.writeText(normalized, Charsets.UTF_8)
        chmod777(target)
        refresh()
        return target
    }

    fun deleteScript(fileName: String): Boolean {
        val safeName = File(fileName).name
        val target = File(scriptsDir, safeName)
        val deleted = target.exists() && target.delete()
        if (deleted) {
            refresh()
        }
        return deleted
    }

    fun chmod777(target: File): Boolean {
        if (!target.exists()) return false
        val r = target.setReadable(true, false)
        val w = target.setWritable(true, false)
        val x = target.setExecutable(true, false)
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        if (!osName.contains("win")) {
            val escaped = target.absolutePath.replace("\"", "\\\"")
            val flag = if (target.isDirectory) "-R 777" else "777"
            try {
                val suProc = ProcessBuilder("su", "-c", "chmod $flag \"$escaped\"")
                    .redirectErrorStream(true)
                    .start()
                suProc.waitFor()
                if (suProc.exitValue() == 0) return true
            } catch (_: Throwable) {
                // Fall back to standard chmod
            }
            try {
                val args = if (target.isDirectory) {
                    listOf("chmod", "-R", "777", target.absolutePath)
                } else {
                    listOf("chmod", "777", target.absolutePath)
                }
                val proc = ProcessBuilder(args)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor()
                if (proc.exitValue() == 0) return true
            } catch (_: Throwable) {
                // Fall back to Java File permissions
            }
        }
        return r || w || x
    }

    companion object {
        private val DEFAULT_BUILT_IN_NAMES = setOf(
            "01_env_check.sh",
            "02_ai_ask.sh",
            "03_game_logcat_audit.sh",
            "04_perf_monitor.sh",
            "05_apk_security_audit.sh",
            "06_custom_tool_slot.sh"
        )

        fun parseMetadata(fileName: String, content: String): Triple<String, String, List<ScriptParamDef>> {
            var title = fileName
            var desc = ""
            val params = mutableListOf<ScriptParamDef>()

            content.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                when {
                    line.startsWith("# @title") -> {
                        val parsed = line.removePrefix("# @title").trim()
                        if (parsed.isNotEmpty()) title = parsed
                    }
                    line.startsWith("# @desc") -> {
                        desc = line.removePrefix("# @desc").trim()
                    }
                    line.startsWith("# @param") -> {
                        val rawParam = line.removePrefix("# @param").trim()
                        if (rawParam.isNotEmpty()) {
                            val parts = rawParam.split("|", limit = 3)
                            val name = parts[0].trim()
                            if (name.isNotEmpty()) {
                                val label = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: name
                                val defaultValue = parts.getOrNull(2)?.trim() ?: ""
                                params.add(ScriptParamDef(name = name, label = label, defaultValue = defaultValue))
                            }
                        }
                    }
                }
            }

            return Triple(title, desc, params)
        }
    }
}

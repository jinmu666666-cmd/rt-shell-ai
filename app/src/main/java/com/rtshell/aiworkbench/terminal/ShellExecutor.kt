package com.rtshell.aiworkbench.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ShellExecutor(private val workDir: File) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lineIdGen = AtomicLong(0L)

    private val _lines = MutableStateFlow<List<TerminalLine>>(emptyList())
    val lines: StateFlow<List<TerminalLine>> = _lines.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _shellMode = MutableStateFlow(ShellMode.ROOT_SU)
    val shellMode: StateFlow<ShellMode> = _shellMode.asStateFlow()

    private val _lastExitCode = MutableStateFlow<Int?>(null)
    val lastExitCode: StateFlow<Int?> = _lastExitCode.asStateFlow()

    private val _rootAvailable = MutableStateFlow<Boolean?>(null)
    val rootAvailable: StateFlow<Boolean?> = _rootAvailable.asStateFlow()

    private val processLock = Any()
    @Volatile
    private var currentProcess: Process? = null
    @Volatile
    private var currentWriter: BufferedWriter? = null
    @Volatile
    private var currentJob: Job? = null

    init {
        if (!workDir.exists()) {
            workDir.mkdirs()
        }
    }

    fun setShellMode(mode: ShellMode) {
        _shellMode.value = mode
    }

    suspend fun probeRoot(): Boolean = withContext(Dispatchers.IO) {
        val available = try {
            val process = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                false
            } else {
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.exitValue() == 0 && output.contains("uid=0")
            }
        } catch (_: Throwable) {
            false
        }
        _rootAvailable.value = available
        available
    }

    fun runCommand(command: String, envOverrides: Map<String, String> = emptyMap()) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val env = buildSafeEnvironment(envOverrides)
        launchShellProcess(displayHeader = "$ $trimmed", command = trimmed, env = env)
    }

    fun runScript(
        scriptFile: File,
        paramValues: Map<String, String> = emptyMap(),
        envOverrides: Map<String, String> = emptyMap()
    ) {
        if (!scriptFile.exists()) {
            appendLine("[Error] Script not found: ${scriptFile.absolutePath}", isError = true)
            _lastExitCode.value = 1
            return
        }
        scriptFile.setReadable(true, false)
        scriptFile.setExecutable(true, false)
        val env = buildSafeEnvironment(envOverrides, paramValues)
        val escapedPath = scriptFile.absolutePath.replace("\"", "\\\"")
        val cmd = "sh \"$escapedPath\""
        launchShellProcess(displayHeader = "$ sh ${scriptFile.name}", command = cmd, env = env)
    }

    fun sendInput(input: String) {
        val writer = currentWriter ?: return
        scope.launch {
            try {
                synchronized(writer) {
                    writer.write(input)
                    if (!input.endsWith("\n")) {
                        writer.newLine()
                    }
                    writer.flush()
                }
                appendLine("> $input", isError = false)
            } catch (t: Throwable) {
                appendLine("[Input error] ${t.message ?: t.javaClass.simpleName}", isError = true)
            }
        }
    }

    fun stopCurrent() {
        synchronized(processLock) {
            currentJob?.cancel()
            currentJob = null
            try {
                currentWriter?.close()
            } catch (_: Throwable) {
            }
            currentWriter = null
            currentProcess?.let { proc ->
                try {
                    proc.destroy()
                    if (proc.isAlive) {
                        proc.destroyForcibly()
                    }
                } catch (_: Throwable) {
                }
            }
            currentProcess = null
            if (_isRunning.value) {
                _isRunning.value = false
                appendLine("[Process stopped by user]", isError = true)
            }
        }
    }

    fun clear() {
        _lines.value = emptyList()
    }

    fun exportOutputText(): String {
        return _lines.value.joinToString("\n") { line ->
            if (line.isError) "[ERR] ${line.text}" else line.text
        }
    }

    internal fun buildSafeEnvironment(
        envOverrides: Map<String, String> = emptyMap(),
        paramValues: Map<String, String> = emptyMap()
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()
        result["WORK_DIR"] = workDir.absolutePath
        result["SCRIPTS_DIR"] = File(workDir, "scripts").absolutePath
        result["AI_PROXY_PORT"] = "18080"
        result["AI_PROXY_URL"] = "http://127.0.0.1:18080"
        result["AI_ACTIVE_PROVIDER"] = ""
        result["AI_ACTIVE_MODEL"] = ""

        envOverrides.forEach { (key, value) ->
            if (!isForbiddenSecretKey(key)) {
                result[key] = value
            }
        }
        paramValues.forEach { (key, value) ->
            if (!isForbiddenSecretKey(key)) {
                result[key] = value
            }
        }
        return result
    }

    private fun isForbiddenSecretKey(key: String): Boolean {
        val upper = key.uppercase()
        return upper.contains("API_KEY") ||
            upper.contains("RAW_KEY") ||
            upper.contains("SECRET_KEY") ||
            upper.contains("PRIVATE_KEY") ||
            upper == "OPENAI_KEY" ||
            upper == "ANTHROPIC_KEY"
    }

    private fun launchShellProcess(
        displayHeader: String,
        command: String,
        env: Map<String, String>
    ) {
        stopCurrent()
        appendLine(displayHeader, isError = false)
        _isRunning.value = true
        _lastExitCode.value = null

        currentJob = scope.launch {
            var process: Process? = null
            try {
                if (!workDir.exists()) workDir.mkdirs()
                val shellCmd = when (_shellMode.value) {
                    ShellMode.ROOT_SU -> listOf("su", "-c", wrapCommandWithExports(command, env))
                    ShellMode.STANDARD_SH -> listOf("sh", "-c", command)
                }
                val pb = ProcessBuilder(shellCmd)
                    .directory(workDir)
                pb.environment().putAll(env)

                process = pb.start()
                synchronized(processLock) {
                    currentProcess = process
                    currentWriter = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
                }

                val stdoutJob = launch {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            appendLine(line ?: "", isError = false)
                        }
                    }
                }
                val stderrJob = launch {
                    BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            appendLine(line ?: "", isError = true)
                        }
                    }
                }

                val exitCode = process.waitFor()
                stdoutJob.join()
                stderrJob.join()
                _lastExitCode.value = exitCode
                if (exitCode != 0) {
                    appendLine("[Exit code: $exitCode]", isError = true)
                }
            } catch (t: Throwable) {
                appendLine("[Execution failed: ${t.message ?: t.javaClass.simpleName}]", isError = true)
                _lastExitCode.value = -1
            } finally {
                synchronized(processLock) {
                    try {
                        currentWriter?.close()
                    } catch (_: Throwable) {
                    }
                    currentWriter = null
                    if (currentProcess === process) {
                        currentProcess = null
                    }
                    _isRunning.value = false
                }
            }
        }
    }

    private fun appendLine(text: String, isError: Boolean) {
        val newLine = TerminalLine(
            id = lineIdGen.incrementAndGet(),
            text = text,
            isError = isError
        )
        synchronized(this) {
            val current = _lines.value
            val updated = if (current.size >= MAX_LINES) {
                current.drop(current.size - MAX_LINES + 1) + newLine
            } else {
                current + newLine
            }
            _lines.value = updated
        }
    }

    companion object {
        const val MAX_LINES = 2000

        internal fun wrapCommandWithExports(command: String, env: Map<String, String>): String {
            if (env.isEmpty()) return command
            val exports = env.entries.mapNotNull { (k, v) ->
                if (!k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) return@mapNotNull null
                val escaped = v.replace("'", "'\\''")
                "export $k='$escaped'"
            }
            return if (exports.isEmpty()) command else "${exports.joinToString("; ")}; $command"
        }
    }
}

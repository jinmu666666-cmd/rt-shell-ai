package com.rtshell.aiworkbench.terminal

import com.rtshell.aiworkbench.ai.AiRequest
import com.rtshell.aiworkbench.ai.UnifiedAiRouter
import com.rtshell.aiworkbench.data.ConfigRepository
import com.rtshell.aiworkbench.data.TrainingRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ScriptAgentStep(
    val step: Int,
    val thought: String,
    val action: String,
    val scriptName: String = "",
    val params: Map<String, String> = emptyMap(),
    val filePath: String = "",
    val outputSummary: String = "",
    val finalAnswer: String = ""
)

data class ScriptAgentState(
    val isRunning: Boolean = false,
    val goal: String = "赢下比赛",
    val statusMessage: String = "待机",
    val steps: List<ScriptAgentStep> = emptyList(),
    val finalSummary: String = ""
)

class AiScriptAgent(
    private val workDir: File,
    private val scriptManager: ScriptManager,
    private val repo: ConfigRepository,
    private val router: UnifiedAiRouter,
    private val commandRunner: ((File, Map<String, String>, Map<String, String>) -> Pair<Int, String>)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        ScriptAgentState(goal = repo.taskSettings.value.defaultGoal)
    )
    val state: StateFlow<ScriptAgentState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    fun start(
        goal: String,
        envOverrides: Map<String, String> = emptyMap(),
        maxRounds: Int = 6
    ) {
        val cleanGoal = goal.trim().ifBlank { repo.taskSettings.value.defaultGoal }
        stop()

        val clampedRounds = maxRounds.coerceIn(1, 15)
        _state.value = ScriptAgentState(
            isRunning = true,
            goal = cleanGoal,
            statusMessage = "正在初始化任务...",
            steps = emptyList(),
            finalSummary = ""
        )

        activeJob = scope.launch {
            val conversationNotes = mutableListOf<String>()
            try {
                for (round in 1..clampedRounds) {
                    if (!isActive || !_state.value.isRunning) break

                    val allowedSet = repo.taskSettings.value.aiAllowedScripts
                    val allowedScripts = scriptManager.scripts.value.filter { it.fileName in allowedSet }

                    _state.value = _state.value.copy(
                        statusMessage = "第 $round/$clampedRounds 轮: 请求 AI 决策..."
                    )

                    val systemPrompt = buildSystemPrompt(allowedScripts)
                    val userPrompt = buildRoundPrompt(cleanGoal, round, clampedRounds, allowedScripts, conversationNotes)

                    val result = router.completeChat(
                        request = AiRequest(
                            messages = listOf("user" to userPrompt),
                            systemPrompt = systemPrompt,
                            temperature = 0.2,
                            maxTokens = 1024,
                            stream = false,
                            jsonMode = true
                        ),
                        source = "SCRIPT_AGENT"
                    )

                    if (!isActive || !_state.value.isRunning) break

                    val completed = result.getOrElse { err ->
                        val msg = err.message ?: "AI 请求失败"
                        _state.value = _state.value.copy(
                            isRunning = false,
                            statusMessage = "执行失败: $msg"
                        )
                        return@launch
                    }

                    val decision = parseAgentDecision(completed.fullText).copy(step = round)
                    var toolOutput = ""

                    when (decision.action) {
                        "run_script" -> {
                            val reqScript = File(decision.scriptName).name
                            if (reqScript.isBlank() || reqScript !in allowedSet) {
                                toolOutput = "[拒绝] 脚本 '$reqScript' 未开启「允许 AI 调用」开关。"
                            } else {
                                val targetFile = scriptManager.scripts.value
                                    .firstOrNull { it.fileName == reqScript }
                                    ?.let { File(it.filePath) }
                                if (targetFile == null || !targetFile.exists()) {
                                    toolOutput = "[错误] 未找到脚本文件: $reqScript"
                                } else {
                                    _state.value = _state.value.copy(
                                        statusMessage = "第 $round 轮: 运行 $reqScript..."
                                    )
                                    val safeEnv = buildSafeEnv(envOverrides, decision.params)
                                    val (exitCode, rawOut) = executeScript(targetFile, decision.params, safeEnv)
                                    toolOutput = "exit=$exitCode\n${rawOut.take(3000)}"
                                }
                            }
                        }

                        "read_file" -> {
                            toolOutput = readWorkDirFileSafe(decision.filePath)
                        }

                        "finish" -> {
                            val summary = decision.finalAnswer.ifBlank { decision.thought.ifBlank { "任务已完成" } }
                            val finishedStep = decision.copy(outputSummary = "任务结束", finalAnswer = summary)
                            repo.appendTrainingRecord(
                                TrainingRecord(
                                    id = UUID.randomUUID().toString(),
                                    taskType = "SCRIPT_AGENT",
                                    goal = cleanGoal,
                                    inputContext = userPrompt.take(1500),
                                    aiOutput = completed.fullText,
                                    actionTaken = "finish",
                                    toolOutput = summary
                                )
                            )
                            _state.value = _state.value.copy(
                                isRunning = false,
                                statusMessage = "已完成",
                                steps = _state.value.steps + finishedStep,
                                finalSummary = summary
                            )
                            return@launch
                        }

                        else -> {
                            toolOutput = "[提示] 未识别动作 '${decision.action}'，请使用 run_script / read_file / finish。"
                        }
                    }

                    repo.appendTrainingRecord(
                        TrainingRecord(
                            id = UUID.randomUUID().toString(),
                            taskType = "SCRIPT_AGENT",
                            goal = cleanGoal,
                            inputContext = userPrompt.take(1500),
                            aiOutput = completed.fullText,
                            actionTaken = "${decision.action}:${decision.scriptName.ifBlank { decision.filePath }}",
                            toolOutput = toolOutput.take(1500)
                        )
                    )

                    val stepRecorded = decision.copy(outputSummary = toolOutput.take(800))
                    _state.value = _state.value.copy(
                        steps = _state.value.steps + stepRecorded
                    )
                    conversationNotes.add(
                        "Round $round (${decision.action} ${decision.scriptName.ifBlank { decision.filePath }}): ${toolOutput.take(1200)}"
                    )
                }

                if (_state.value.isRunning) {
                    val lastOut = _state.value.steps.lastOrNull()?.outputSummary.orEmpty()
                    _state.value = _state.value.copy(
                        isRunning = false,
                        statusMessage = "已达到最大轮数 ($clampedRounds)",
                        finalSummary = _state.value.finalSummary.ifBlank { lastOut.ifBlank { "已完成 $clampedRounds 轮执行" } }
                    )
                }
            } catch (_: CancellationException) {
                _state.value = _state.value.copy(
                    isRunning = false,
                    statusMessage = "已手动停止"
                )
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    isRunning = false,
                    statusMessage = "异常: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        activeProcess?.let { proc ->
            runCatching { proc.destroyForcibly() }
        }
        activeProcess = null
        if (_state.value.isRunning) {
            _state.value = _state.value.copy(
                isRunning = false,
                statusMessage = "已手动停止"
            )
        }
    }

    internal fun readWorkDirFileSafe(relativePath: String): String {
        val cleaned = relativePath.trim()
        if (cleaned.isEmpty()) return "[错误] filePath 不能为空"
        return try {
            val baseCanonical = workDir.canonicalFile
            val candidate = File(baseCanonical, cleaned).canonicalFile
            val basePath = baseCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
            if (candidate.path != baseCanonical.path && !candidate.path.startsWith(basePath)) {
                "[拒绝] 禁止读取工作区目录之外的路径: $cleaned"
            } else if (!candidate.exists() || !candidate.isFile) {
                "[错误] 文件不存在: $cleaned"
            } else {
                candidate.readText(Charsets.UTF_8).take(4000)
            }
        } catch (t: Throwable) {
            "[错误] 读取文件失败: ${t.message}"
        }
    }

    private fun executeScript(
        scriptFile: File,
        params: Map<String, String>,
        safeEnv: Map<String, String>
    ): Pair<Int, String> {
        commandRunner?.let { runner ->
            return runner(scriptFile, params, safeEnv)
        }
        return try {
            val escapedPath = scriptFile.absolutePath.replace("\"", "\\\"")
            val useRoot = !System.getProperty("os.name").orEmpty().lowercase().contains("win")
            val pb = if (useRoot) {
                val cmd = ShellExecutor.wrapCommandWithExports("sh \"$escapedPath\"", safeEnv)
                ProcessBuilder("su", "-c", cmd)
            } else {
                ProcessBuilder("sh", scriptFile.absolutePath)
            }
            pb.directory(workDir)
            pb.redirectErrorStream(true)
            pb.environment().putAll(safeEnv)
            val proc = pb.start()
            activeProcess = proc
            val finished = proc.waitFor(25, TimeUnit.SECONDS)
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (!finished) {
                proc.destroyForcibly()
                return -1 to "$output\n[超时] 脚本运行超过 25 秒已中断"
            }
            proc.exitValue() to output
        } catch (t: Throwable) {
            -1 to "[执行失败] ${t.message}"
        } finally {
            activeProcess = null
        }
    }

    private fun buildSafeEnv(
        envOverrides: Map<String, String>,
        params: Map<String, String>
    ): Map<String, String> {
        val out = linkedMapOf<String, String>()
        envOverrides.forEach { (k, v) ->
            if (!isSensitiveKey(k)) out[k] = v
        }
        params.forEach { (k, v) ->
            val clean = k.trim()
            if (clean.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && !isSensitiveKey(clean)) {
                out[clean] = v
            }
        }
        out["WORK_DIR"] = workDir.absolutePath
        return out
    }

    private fun isSensitiveKey(name: String): Boolean {
        val u = name.uppercase()
        return u.contains("KEY") || u.contains("SECRET") || u.contains("TOKEN")
    }

    private fun buildSystemPrompt(allowedScripts: List<ShellScriptItem>): String {
        val scriptCatalog = if (allowedScripts.isEmpty()) {
            "（当前没有任何脚本开启「允许 AI 调用」开关，你只能使用 read_file 读取工作区文件或 finish 总结回答。）"
        } else {
            allowedScripts.joinToString("\n") { s ->
                val paramDesc = if (s.params.isEmpty()) "无参数" else s.params.joinToString(", ") { "${it.name}(默认:${it.defaultValue})" }
                "- ${s.fileName} | ${s.title}: ${s.description} | 参数: $paramDesc"
            }
        }
        return """
            你是「AI游戏脚本」任务执行代理。请围绕用户的任务目标，严格以 JSON 格式回复下一步决策（不要输出多余解释）：
            可用动作：
            1) {"thought":"分析","action":"run_script","script":"脚本文件名.sh","params":{"参数名":"值"}}
            2) {"thought":"分析","action":"read_file","file_path":"工作区内相对路径"}
            3) {"thought":"总结","action":"finish","final_answer":"最终结论"}

            已授权可调用的脚本列表：
            $scriptCatalog
        """.trimIndent()
    }

    private fun buildRoundPrompt(
        goal: String,
        round: Int,
        maxRounds: Int,
        allowedScripts: List<ShellScriptItem>,
        history: List<String>
    ): String {
        val historyBlock = if (history.isEmpty()) "暂无历史执行记录" else history.joinToString("\n")
        return """
            当前任务目标: $goal
            进度: 第 $round / $maxRounds 轮
            已授权脚本数量: ${allowedScripts.size}
            历史记录:
            $historyBlock

            请给出本轮 JSON 决策。
        """.trimIndent()
    }

    companion object {
        fun parseAgentDecision(raw: String): ScriptAgentStep {
            val trimmed = raw.trim()
            val candidate = extractJsonObject(trimmed)
            if (candidate != null) {
                runCatching {
                    val obj = JSONObject(candidate)
                    val paramsMap = linkedMapOf<String, String>()
                    obj.optJSONObject("params")?.let { pObj ->
                        val keys = pObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            paramsMap[k] = pObj.optString(k, "")
                        }
                    }
                    return ScriptAgentStep(
                        step = 0,
                        thought = obj.optString("thought", ""),
                        action = obj.optString("action", "finish").lowercase(),
                        scriptName = obj.optString("script", obj.optString("script_name", "")),
                        params = paramsMap,
                        filePath = obj.optString("file_path", obj.optString("filePath", "")),
                        finalAnswer = obj.optString("final_answer", obj.optString("finalAnswer", ""))
                    )
                }
            }
            return ScriptAgentStep(
                step = 0,
                thought = "直接输出文本回复",
                action = "finish",
                finalAnswer = trimmed
            )
        }

        private fun extractJsonObject(text: String): String? {
            val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?})\\s*```", RegexOption.IGNORE_CASE)
            fenceRegex.find(text)?.groupValues?.getOrNull(1)?.let { return it }
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            return if (start >= 0 && end > start) text.substring(start, end + 1) else null
        }
    }
}

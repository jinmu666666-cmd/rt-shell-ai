package com.rtshell.aiworkbench.terminal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.rtshell.aiworkbench.ai.AiRequest
import com.rtshell.aiworkbench.ai.UnifiedAiRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

enum class ScreenControlMode(val label: String, val desc: String) {
    AUTO_RUN("全自动操控", "连续读屏→AI决策→自动执行，点击悬浮胶囊即刻暂停"),
    STEP_CONFIRM("单步确认", "每步给出AI决策后自动暂停，需点击放行才执行"),
    OBSERVE_ONLY("只读观察", "仅周期性读屏并输出AI诊断，绝不执行点击滑动")
}

data class ScreenAction(
    val thought: String,
    val action: String,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val text: String = "",
    val durationMs: Int = 300,
    val reason: String = ""
)

data class ScreenControlState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val waitingStepConfirm: Boolean = false,
    val mode: ScreenControlMode = ScreenControlMode.AUTO_RUN,
    val goal: String = "赢下比赛",
    val stepCount: Int = 0,
    val maxSteps: Int = 15,
    val stepIntervalMs: Long = 1500L,
    val useVision: Boolean = true,
    val useUiTree: Boolean = true,
    val pendingAction: ScreenAction? = null,
    val lastThought: String = "",
    val lastAction: String = "",
    val statusMessage: String = "待机",
    val logs: List<String> = emptyList(),
    val targetPackage: String = "",
    val targetAppName: String = "不限定（当前前台）",
    val autoLaunchTarget: Boolean = true,
    val restrictToTargetApp: Boolean = true,
    val currentForegroundPackage: String = "",
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400
)

object ScreenControlRuntime {
    private val _state = MutableStateFlow(ScreenControlState())
    val state: StateFlow<ScreenControlState> = _state.asStateFlow()

    @Volatile
    private var stopHandler: (() -> Unit)? = null

    fun registerStopHandler(handler: (() -> Unit)?) {
        stopHandler = handler
    }

    fun updateState(newState: ScreenControlState) {
        _state.value = newState
    }

    fun togglePause() {
        val current = _state.value
        if (!current.isRunning) return
        if (current.isPaused) {
            resume()
        } else {
            pause()
        }
    }

    fun pause() {
        val current = _state.value
        if (!current.isRunning || current.isPaused) return
        _state.value = current.copy(
            isPaused = true,
            statusMessage = "已暂停 · 等待继续",
            logs = (current.logs + "[暂停] 用户暂停了屏幕操控").takeLast(MAX_LOG_LINES)
        )
    }

    fun resume() {
        val current = _state.value
        if (!current.isRunning) return
        _state.value = current.copy(
            isPaused = false,
            waitingStepConfirm = false,
            statusMessage = "已恢复运行...",
            logs = (current.logs + "[继续] 恢复屏幕操控").takeLast(MAX_LOG_LINES)
        )
    }

    fun confirmNextStep() {
        val current = _state.value
        if (!current.isRunning) return
        _state.value = current.copy(
            isPaused = false,
            waitingStepConfirm = false,
            statusMessage = "已放行当前步骤，正在执行...",
            logs = (current.logs + "[放行] 用户确认执行单步动作").takeLast(MAX_LOG_LINES)
        )
    }

    fun requestStop() {
        val current = _state.value
        _state.value = current.copy(
            isRunning = false,
            isPaused = false,
            waitingStepConfirm = false,
            pendingAction = null,
            statusMessage = "已结束",
            logs = (current.logs + "[结束] 用户终止了屏幕操控").takeLast(MAX_LOG_LINES)
        )
        stopHandler?.invoke()
    }

    internal const val MAX_LOG_LINES = 150
}

class ScreenControlEngine(
    private val workDir: File,
    private val router: UnifiedAiRouter,
    private val onRecordTraining: ((com.rtshell.aiworkbench.data.TrainingRecord) -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processLock = Any()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    internal var commandExecutorOverride: ((String, Long) -> Boolean)? = null
    internal var commandOutputOverride: ((String, Long) -> Pair<Boolean, String>)? = null

    val state: StateFlow<ScreenControlState> = ScreenControlRuntime.state

    init {
        if (!workDir.exists()) {
            workDir.mkdirs()
        }
        ScreenControlRuntime.registerStopHandler { stopInternal(fromRuntime = true) }
    }

    fun start(
        goal: String,
        mode: ScreenControlMode = ScreenControlMode.AUTO_RUN,
        maxSteps: Int = 15,
        stepIntervalMs: Long = 1500L,
        useVision: Boolean = true,
        useUiTree: Boolean = true,
        targetPackage: String = "",
        targetAppName: String = "不限定（当前前台）",
        autoLaunchTarget: Boolean = true,
        restrictToTargetApp: Boolean = true
    ) {
        val trimmedGoal = goal.trim()
        if (trimmedGoal.isEmpty()) {
            updateState {
                it.copy(
                    isRunning = false,
                    statusMessage = "请先输入操控目标",
                    logs = appendLog(it.logs, "[错误] 操控目标不能为空")
                )
            }
            return
        }

        stopInternal(fromRuntime = false)
        ScreenControlRuntime.registerStopHandler { stopInternal(fromRuntime = true) }

        val clampedSteps = maxSteps.coerceIn(1, 50)
        val clampedInterval = stepIntervalMs.coerceIn(300L, 15000L)
        val cleanPkg = targetPackage.trim()
        val cleanAppName = targetAppName.ifBlank { if (cleanPkg.isNotEmpty()) cleanPkg else "不限定（当前前台）" }

        ScreenControlRuntime.updateState(
            ScreenControlState(
                isRunning = true,
                isPaused = false,
                waitingStepConfirm = false,
                mode = mode,
                goal = trimmedGoal,
                stepCount = 0,
                maxSteps = clampedSteps,
                stepIntervalMs = clampedInterval,
                useVision = useVision,
                useUiTree = useUiTree,
                pendingAction = null,
                statusMessage = "正在初始化 [${mode.label}]...",
                logs = listOf("[启动] 模式=${mode.label}, 目标=$trimmedGoal, 目标应用=$cleanAppName ($cleanPkg), 最大步数=$clampedSteps"),
                targetPackage = cleanPkg,
                targetAppName = cleanAppName,
                autoLaunchTarget = autoLaunchTarget,
                restrictToTargetApp = restrictToTargetApp
            )
        )

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            var lastActionSig: Triple<String, Int, Int>? = null
            var repeatCount = 0

            try {
                val (width, height) = detectScreenResolution()
                updateState {
                    it.copy(
                        screenWidth = width,
                        screenHeight = height,
                        logs = appendLog(it.logs, "[分辨率] 检测到屏幕分辨率 ${width}x${height}")
                    )
                }

                if (cleanPkg.isNotBlank() && autoLaunchTarget) {
                    updateState { it.copy(statusMessage = "正在拉起目标软件: $cleanAppName...") }
                    val launched = runSuCommand("monkey -p $cleanPkg -c android.intent.category.LAUNCHER 1", timeoutSeconds = 8)
                    appendStateLog(
                        if (launched) "[拉起] 已尝试启动 $cleanPkg"
                        else "[警告] 拉起 $cleanPkg 失败或未安装"
                    )
                    if (launched) {
                        delay(1200)
                    }
                }

                for (step in 1..clampedSteps) {
                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                    waitWhilePaused()
                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break

                    val fgPkg = detectForegroundPackage()
                    if (fgPkg.isNotBlank()) {
                        updateState { it.copy(currentForegroundPackage = fgPkg) }
                    }

                    if (cleanPkg.isNotBlank() && restrictToTargetApp &&
                        fgPkg.isNotBlank() && fgPkg != cleanPkg && fgPkg != WORKBENCH_PACKAGE
                    ) {
                        updateState {
                            it.copy(
                                isPaused = true,
                                currentForegroundPackage = fgPkg,
                                statusMessage = "非目标软件，已自动保护暂停",
                                logs = appendLog(it.logs, "[保护暂停] 当前前台为 $fgPkg，非目标软件 $cleanPkg")
                            )
                        }
                        waitWhilePaused()
                        if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                        continue
                    }

                    updateState {
                        it.copy(
                            stepCount = step,
                            statusMessage = "第 $step/$clampedSteps 步: 正在读取屏幕..."
                        )
                    }

                    val screenshotB64 = if (useVision) captureScreenBase64() else null
                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break

                    val uiSummary = if (useUiTree) captureUiTreeSummary() else ""
                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break

                    if (screenshotB64 == null && uiSummary.isBlank()) {
                        appendStateLog("[警告] 第 $step 步未能读取截图或控件树，请确认 Root 权限")
                    }

                    updateState {
                        it.copy(statusMessage = "第 $step/$clampedSteps 步: 正在请求 AI 决策...")
                    }

                    val prompt = buildStepPrompt(
                        goal = trimmedGoal,
                        mode = mode,
                        step = step,
                        maxSteps = clampedSteps,
                        uiSummary = uiSummary,
                        history = history,
                        hasScreenshot = screenshotB64 != null,
                        targetAppName = cleanAppName,
                        targetPackage = cleanPkg,
                        foregroundPkg = fgPkg,
                        screenWidth = width,
                        screenHeight = height
                    )

                    val systemPrompt = buildSystemPrompt(
                        observeOnly = mode == ScreenControlMode.OBSERVE_ONLY,
                        targetAppName = cleanAppName,
                        targetPackage = cleanPkg,
                        screenWidth = width,
                        screenHeight = height
                    )

                    val result = router.completeChat(
                        request = AiRequest(
                            messages = listOf("user" to prompt),
                            systemPrompt = systemPrompt,
                            temperature = 0.2,
                            maxTokens = 512,
                            stream = false,
                            jsonMode = true,
                            imageBase64 = screenshotB64,
                            imageMimeType = "image/jpeg"
                        ),
                        source = "SCREEN_CTRL"
                    )

                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break

                    val completed = result.getOrElse { err ->
                        val msg = err.message ?: "AI 请求失败"
                        updateState {
                            it.copy(
                                isRunning = false,
                                isPaused = false,
                                waitingStepConfirm = false,
                                statusMessage = "AI 决策失败: $msg",
                                logs = appendLog(it.logs, "[错误] $msg")
                            )
                        }
                        return@launch
                    }

                    val action = parseScreenAction(completed.fullText)
                    if (action == null) {
                        val rawPreview = completed.fullText.take(120).replace("\n", " ")
                        appendStateLog("[第 $step 步] JSON 解析失败: $rawPreview")
                        history.add("Step $step: parse_failed")
                        delay(500)
                        continue
                    }

                    val actionDesc = formatActionSummary(action)
                    onRecordTraining?.invoke(
                        com.rtshell.aiworkbench.data.TrainingRecord(
                            id = java.util.UUID.randomUUID().toString(),
                            taskType = "SCREEN_CONTROL",
                            goal = trimmedGoal,
                            inputContext = "step=$step/$clampedSteps, mode=${mode.name}, fg=$fgPkg, ui=${uiSummary.take(600)}",
                            aiOutput = completed.fullText,
                            actionTaken = actionDesc
                        )
                    )
                    updateState {
                        it.copy(
                            lastThought = action.thought,
                            lastAction = actionDesc,
                            logs = appendLog(it.logs, "[第 $step 步] 思考: ${action.thought} -> $actionDesc")
                        )
                    }
                    history.add("Step $step: $actionDesc (${action.thought.take(60)})")

                    if (action.action == "done") {
                        updateState {
                            it.copy(
                                isRunning = false,
                                isPaused = false,
                                waitingStepConfirm = false,
                                pendingAction = null,
                                statusMessage = "已完成: ${action.reason.ifBlank { "目标达成" }}",
                                logs = appendLog(it.logs, "[完成] ${action.reason.ifBlank { "AI 判断任务已完成" }}")
                            )
                        }
                        return@launch
                    }

                    if (action.action != "wait") {
                        val sig = Triple(action.action, action.x, action.y)
                        if (sig == lastActionSig) {
                            repeatCount += 1
                        } else {
                            lastActionSig = sig
                            repeatCount = 1
                        }
                        if (repeatCount >= 3) {
                            repeatCount = 0
                            updateState {
                                it.copy(
                                    isPaused = true,
                                    statusMessage = "检测到连续重复操作，已自动暂停防耗额度",
                                    logs = appendLog(it.logs, "[防循环暂停] 连续 3 次相同动作 $actionDesc，已自动暂停")
                                )
                            }
                            waitWhilePaused()
                            if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                        }
                    }

                    when (mode) {
                        ScreenControlMode.OBSERVE_ONLY -> {
                            updateState {
                                it.copy(
                                    pendingAction = null,
                                    statusMessage = "只读观察 #$step: ${action.thought.take(36)}"
                                )
                            }
                            appendStateLog("[只读观察] 未执行任何 input 操作")
                        }

                        ScreenControlMode.STEP_CONFIRM -> {
                            updateState {
                                it.copy(
                                    isPaused = true,
                                    waitingStepConfirm = true,
                                    pendingAction = action,
                                    statusMessage = "等待单步放行 #$step: $actionDesc"
                                )
                            }
                            waitWhilePaused()
                            if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                            updateState {
                                it.copy(
                                    pendingAction = null,
                                    waitingStepConfirm = false,
                                    statusMessage = "正在执行 #$step: $actionDesc"
                                )
                            }
                            executeActionWithScopeCheck(action, cleanPkg, restrictToTargetApp)
                        }

                        ScreenControlMode.AUTO_RUN -> {
                            waitWhilePaused()
                            if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                            updateState {
                                it.copy(
                                    pendingAction = null,
                                    statusMessage = "第 $step/$clampedSteps 步: 执行 $actionDesc"
                                )
                            }
                            executeActionWithScopeCheck(action, cleanPkg, restrictToTargetApp)
                        }
                    }

                    if (!isActive || !ScreenControlRuntime.state.value.isRunning) break
                    delay(clampedInterval)
                }

                if (isActive && ScreenControlRuntime.state.value.isRunning) {
                    updateState {
                        it.copy(
                            isRunning = false,
                            isPaused = false,
                            waitingStepConfirm = false,
                            pendingAction = null,
                            statusMessage = "已达到最大步数 ($clampedSteps)",
                            logs = appendLog(it.logs, "[结束] 达到最大步数限制 $clampedSteps")
                        )
                    }
                }
            } catch (_: CancellationException) {
                // Handled by stopInternal
            } catch (t: Throwable) {
                updateState {
                    it.copy(
                        isRunning = false,
                        isPaused = false,
                        waitingStepConfirm = false,
                        pendingAction = null,
                        statusMessage = "异常中断: ${t.message ?: t.javaClass.simpleName}",
                        logs = appendLog(it.logs, "[异常] ${t.message ?: t.javaClass.simpleName}")
                    )
                }
            }
        }
    }

    fun pause() = ScreenControlRuntime.pause()

    fun resume() = ScreenControlRuntime.resume()

    fun togglePause() = ScreenControlRuntime.togglePause()

    fun confirmNextStep() = ScreenControlRuntime.confirmNextStep()

    fun stop() {
        stopInternal(fromRuntime = false)
    }

    fun exportReportMarkdown(): String {
        val s = ScreenControlRuntime.state.value
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        return buildString {
            appendLine("# RT-Shell 屏幕操控报告")
            appendLine()
            appendLine("- **导出时间**: $ts")
            appendLine("- **运行模式**: ${s.mode.label} (${s.mode.name})")
            appendLine("- **目标任务**: ${s.goal.ifBlank { "未设置" }}")
            appendLine("- **目标软件**: ${s.targetAppName} (${s.targetPackage.ifBlank { "不限定" }})")
            appendLine("- **屏幕分辨率**: ${s.screenWidth}x${s.screenHeight}")
            appendLine("- **当前状态**: ${s.statusMessage} (步数 ${s.stepCount}/${s.maxSteps})")
            if (s.lastThought.isNotBlank()) {
                appendLine("- **最后思考**: ${s.lastThought}")
            }
            if (s.lastAction.isNotBlank()) {
                appendLine("- **最后动作**: `${s.lastAction}`")
            }
            appendLine()
            appendLine("## 执行日志")
            appendLine()
            if (s.logs.isEmpty()) {
                appendLine("_暂无日志_")
            } else {
                s.logs.forEach { appendLine("- $it") }
            }
        }
    }

    private suspend fun executeActionWithScopeCheck(
        action: ScreenAction,
        targetPkg: String,
        restrictToTarget: Boolean
    ) {
        if (targetPkg.isNotBlank() && restrictToTarget && action.action != "wait") {
            val fg = detectForegroundPackage()
            if (fg.isNotBlank() && fg != targetPkg && fg != WORKBENCH_PACKAGE) {
                updateState {
                    it.copy(
                        isPaused = true,
                        currentForegroundPackage = fg,
                        statusMessage = "非目标软件，已自动保护暂停",
                        logs = appendLog(it.logs, "[保护暂停] 执行前检测到前台为 $fg，拦截 ${action.action}")
                    )
                }
                return
            }
        }
        executeAction(action)
    }

    private suspend fun waitWhilePaused() {
        while (ScreenControlRuntime.state.value.isRunning && ScreenControlRuntime.state.value.isPaused) {
            delay(150)
        }
    }

    private fun stopInternal(fromRuntime: Boolean) {
        synchronized(processLock) {
            activeJob?.cancel()
            activeJob = null
            activeProcess?.let { proc ->
                try {
                    proc.destroy()
                    if (proc.isAlive) {
                        proc.destroyForcibly()
                    }
                } catch (_: Throwable) {
                }
            }
            activeProcess = null
        }
        if (!fromRuntime) {
            val current = ScreenControlRuntime.state.value
            if (current.isRunning || current.isPaused || current.waitingStepConfirm) {
                ScreenControlRuntime.updateState(
                    current.copy(
                        isRunning = false,
                        isPaused = false,
                        waitingStepConfirm = false,
                        pendingAction = null,
                        statusMessage = "已停止",
                        logs = appendLog(current.logs, "[停止] 屏幕操控已停止")
                    )
                )
            }
        }
    }

    private fun detectScreenResolution(): Pair<Int, Int> {
        val (ok, output) = runSuCommandWithOutput("wm size", timeoutSeconds = 4)
        if (ok) {
            parseWmSize(output)?.let { return it }
        }
        return 1080 to 2400
    }

    private fun detectForegroundPackage(): String {
        val (ok1, out1) = runSuCommandWithOutput("dumpsys activity activities", timeoutSeconds = 5)
        if (ok1) {
            val pkg = parseForegroundPackage(out1)
            if (pkg.isNotEmpty()) return pkg
        }
        val (ok2, out2) = runSuCommandWithOutput("dumpsys window", timeoutSeconds = 5)
        if (ok2) {
            val pkg = parseForegroundPackage(out2)
            if (pkg.isNotEmpty()) return pkg
        }
        return ""
    }

    private fun captureScreenBase64(): String? {
        val tmpPng = File(workDir, "screen_ctrl_tmp.png")
        val escaped = tmpPng.absolutePath.replace("\"", "\\\"")
        val ok = runSuCommand("screencap -p \"$escaped\"", timeoutSeconds = 8)
        if (!ok || !tmpPng.exists() || tmpPng.length() == 0L) {
            return null
        }
        return try {
            val rawBitmap = BitmapFactory.decodeFile(tmpPng.absolutePath) ?: return null
            val scaled = if (rawBitmap.width > MAX_CAPTURE_WIDTH) {
                val ratio = MAX_CAPTURE_WIDTH.toFloat() / rawBitmap.width.toFloat()
                val targetHeight = (rawBitmap.height * ratio).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(rawBitmap, MAX_CAPTURE_WIDTH, targetHeight, true).also {
                    if (it !== rawBitmap) rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
            scaled.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        }
    }

    private fun captureUiTreeSummary(): String {
        val tmpXml = File(workDir, "screen_ctrl_ui.xml")
        val escaped = tmpXml.absolutePath.replace("\"", "\\\"")
        val ok = runSuCommand("uiautomator dump \"$escaped\"", timeoutSeconds = 8)
        if (!ok || !tmpXml.exists() || tmpXml.length() == 0L) {
            return ""
        }
        return try {
            val xml = tmpXml.readText(Charsets.UTF_8)
            parseUiHierarchyXml(xml)
        } catch (_: Throwable) {
            ""
        }
    }

    private fun executeAction(action: ScreenAction) {
        when (action.action) {
            "tap" -> runSuCommand("input tap ${action.x} ${action.y}", timeoutSeconds = 5)
            "swipe" -> {
                val dur = action.durationMs.coerceIn(50, 5000)
                runSuCommand("input swipe ${action.x} ${action.y} ${action.x2} ${action.y2} $dur", timeoutSeconds = 8)
            }
            "text" -> {
                val escaped = action.text
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace(" ", "%s")
                runSuCommand("input text \"$escaped\"", timeoutSeconds = 5)
            }
            "back" -> runSuCommand("input keyevent 4", timeoutSeconds = 5)
            "home" -> runSuCommand("input keyevent 3", timeoutSeconds = 5)
            "wait" -> {
                val ms = action.durationMs.coerceIn(200, 10000)
                try {
                    Thread.sleep(ms.toLong())
                } catch (_: InterruptedException) {
                }
            }
        }
    }

    private fun runSuCommand(cmd: String, timeoutSeconds: Long): Boolean {
        commandExecutorOverride?.let { return it(cmd, timeoutSeconds) }
        commandOutputOverride?.let { return it(cmd, timeoutSeconds).first }
        return runSuCommandWithOutput(cmd, timeoutSeconds).first
    }

    private fun runSuCommandWithOutput(cmd: String, timeoutSeconds: Long): Pair<Boolean, String> {
        commandOutputOverride?.let { return it(cmd, timeoutSeconds) }
        commandExecutorOverride?.let { return it(cmd, timeoutSeconds) to "" }
        return try {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            synchronized(processLock) {
                activeProcess = proc
            }
            val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false to ""
            } else {
                val out = proc.inputStream.bufferedReader().use { it.readText() }
                (proc.exitValue() == 0) to out
            }
        } catch (_: Throwable) {
            false to ""
        } finally {
            synchronized(processLock) {
                activeProcess = null
            }
        }
    }

    private fun buildSystemPrompt(
        observeOnly: Boolean,
        targetAppName: String,
        targetPackage: String,
        screenWidth: Int,
        screenHeight: Int
    ): String {
        val targetInfo = if (targetPackage.isNotBlank()) {
            "目标软件: $targetAppName ($targetPackage)"
        } else {
            "目标软件: 当前前台应用"
        }
        val resInfo = "设备屏幕分辨率: ${screenWidth}x${screenHeight} (坐标范围 x:0..$screenWidth, y:0..$screenHeight)"
        return if (observeOnly) {
            "$OBSERVE_SYSTEM_PROMPT\n$targetInfo\n$resInfo"
        } else {
            "$SYSTEM_PROMPT\n$targetInfo\n$resInfo"
        }
    }

    private fun buildStepPrompt(
        goal: String,
        mode: ScreenControlMode,
        step: Int,
        maxSteps: Int,
        uiSummary: String,
        history: List<String>,
        hasScreenshot: Boolean,
        targetAppName: String,
        targetPackage: String,
        foregroundPkg: String,
        screenWidth: Int,
        screenHeight: Int
    ): String {
        val sb = StringBuilder()
        sb.appendLine("目标任务: $goal")
        sb.appendLine("目标软件: $targetAppName ${if (targetPackage.isNotBlank()) "($targetPackage)" else ""}")
        if (foregroundPkg.isNotBlank()) {
            sb.appendLine("当前前台包名: $foregroundPkg")
        }
        sb.appendLine("屏幕分辨率: ${screenWidth}x${screenHeight}")
        sb.appendLine("运行模式: ${mode.label} (${mode.name})")
        sb.appendLine("当前进度: 第 $step / $maxSteps 步")
        sb.appendLine("是否附带屏幕截图: ${if (hasScreenshot) "是" else "否"}")
        if (history.isNotEmpty()) {
            sb.appendLine("最近操作记录:")
            history.takeLast(5).forEach { sb.appendLine("- $it") }
        }
        if (uiSummary.isNotBlank()) {
            sb.appendLine("当前界面控件树摘要 (已计算中心坐标):")
            sb.appendLine(uiSummary)
        }
        sb.appendLine("请输出严格 JSON。")
        return sb.toString()
    }

    private fun formatActionSummary(action: ScreenAction): String {
        return when (action.action) {
            "tap" -> "tap(${action.x}, ${action.y})"
            "swipe" -> "swipe(${action.x},${action.y} -> ${action.x2},${action.y2})"
            "text" -> "text(\"${action.text.take(24)}\")"
            "wait" -> "wait(${action.durationMs}ms)"
            else -> action.action
        }
    }

    private fun updateState(transform: (ScreenControlState) -> ScreenControlState) {
        ScreenControlRuntime.updateState(transform(ScreenControlRuntime.state.value))
    }

    private fun appendStateLog(line: String) {
        updateState { it.copy(logs = appendLog(it.logs, line)) }
    }

    private fun appendLog(logs: List<String>, line: String): List<String> {
        return (logs + line).takeLast(ScreenControlRuntime.MAX_LOG_LINES)
    }

    companion object {
        private const val MAX_CAPTURE_WIDTH = 720
        private const val WORKBENCH_PACKAGE = "com.rtshell.aiworkbench"
        private val BOUNDS_REGEX = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
        private val WM_SIZE_REGEX = Regex("""(\d+)\s*x\s*(\d+)""")
        private val FG_PATTERNS = listOf(
            Regex("""(?:topResumedActivity|mResumedActivity|ResumedActivity|mFocusedApp)[^}\n]*?\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/"""),
            Regex("""mCurrentFocus=Window\{[^}\n]*?\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
        )

        private const val SYSTEM_PROMPT = """你是 Android 自动化测试与 UI 辅助操控代理。
根据当前屏幕截图和/或 UI 控件树摘要，决定下一步操作，并严格只返回一个 JSON 对象（不要输出额外解释）：
{
  "thought": "简短分析当前界面和下一步原因",
  "action": "tap|swipe|text|back|home|wait|done",
  "x": 0,
  "y": 0,
  "x2": 0,
  "y2": 0,
  "text": "",
  "durationMs": 300,
  "reason": ""
}
规则：
- tap 需要精确的 x, y 坐标；
- swipe 需要起点 (x, y)、终点 (x2, y2) 和 durationMs；
- text 需要填写 text 字段；
- 任务完成时返回 action="done" 并填写 reason。"""

        private const val OBSERVE_SYSTEM_PROMPT = """你是 Android 只读界面诊断助手。
请分析当前屏幕截图和/或 UI 控件树，输出严格 JSON（只允许 action="wait" 或 action="done"，将你的界面观察结论写在 thought 字段）：
{
  "thought": "界面状态诊断与发现的问题",
  "action": "wait",
  "durationMs": 1500,
  "reason": ""
}"""

        fun parseWmSize(output: String): Pair<Int, Int>? {
            val lines = output.lineSequence().toList()
            val overrideLine = lines.firstOrNull { it.contains("Override size", ignoreCase = true) }
            val targetLine = overrideLine ?: lines.firstOrNull { it.contains("Physical size", ignoreCase = true) } ?: output
            val match = WM_SIZE_REGEX.find(targetLine) ?: return null
            val w = match.groupValues[1].toIntOrNull() ?: return null
            val h = match.groupValues[2].toIntOrNull() ?: return null
            return if (w > 0 && h > 0) w to h else null
        }

        fun parseForegroundPackage(output: String): String {
            if (output.isBlank()) return ""
            for (pattern in FG_PATTERNS) {
                val match = pattern.find(output)
                if (match != null) {
                    val pkg = match.groupValues[1].trim()
                    if (pkg.isNotEmpty()) return pkg
                }
            }
            return ""
        }

        fun parseScreenAction(raw: String): ScreenAction? {
            val jsonCandidate = extractJsonObject(raw) ?: return null
            return try {
                val obj = JSONObject(jsonCandidate)
                val action = obj.optString("action", "").trim().lowercase()
                if (action.isEmpty()) return null
                ScreenAction(
                    thought = obj.optString("thought", ""),
                    action = action,
                    x = obj.optInt("x", 0),
                    y = obj.optInt("y", 0),
                    x2 = obj.optInt("x2", 0),
                    y2 = obj.optInt("y2", 0),
                    text = obj.optString("text", ""),
                    durationMs = obj.optInt("durationMs", 300),
                    reason = obj.optString("reason", "")
                )
            } catch (_: Throwable) {
                null
            }
        }

        fun parseUiHierarchyXml(xml: String, maxNodes: Int = 45): String {
            if (xml.isBlank()) return ""
            return try {
                val factory = DocumentBuilderFactory.newInstance()
                val builder = factory.newDocumentBuilder()
                val doc = builder.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
                val nodes = doc.getElementsByTagName("node")
                val lines = mutableListOf<String>()

                for (i in 0 until nodes.length) {
                    if (lines.size >= maxNodes) break
                    val el = nodes.item(i) as? Element ?: continue
                    val clickable = el.getAttribute("clickable") == "true"
                    val editable = el.getAttribute("class").contains("EditText", ignoreCase = true)
                    val text = el.getAttribute("text").trim()
                    val desc = el.getAttribute("content-desc").trim()
                    val resId = el.getAttribute("resource-id").substringAfterLast('/').trim()
                    val bounds = el.getAttribute("bounds")

                    if (!clickable && !editable && text.isEmpty() && desc.isEmpty()) continue
                    val match = BOUNDS_REGEX.find(bounds) ?: continue
                    val x1 = match.groupValues[1].toInt()
                    val y1 = match.groupValues[2].toInt()
                    val x2 = match.groupValues[3].toInt()
                    val y2 = match.groupValues[4].toInt()
                    val cx = (x1 + x2) / 2
                    val cy = (y1 + y2) / 2

                    val shortClass = el.getAttribute("class").substringAfterLast('.').ifBlank { "Node" }
                    val label = when {
                        text.isNotEmpty() -> "'$text'"
                        desc.isNotEmpty() -> "desc='$desc'"
                        resId.isNotEmpty() -> "id=$resId"
                        else -> ""
                    }
                    val tags = buildList {
                        if (clickable) add("clickable")
                        if (editable) add("editable")
                    }.joinToString(",")
                    val tagSuffix = if (tags.isNotEmpty()) " [$tags]" else ""
                    lines.add("[${lines.size + 1}] $shortClass $label @($cx,$cy)$tagSuffix".trim())
                }
                lines.joinToString("\n")
            } catch (_: Throwable) {
                ""
            }
        }

        private fun extractJsonObject(raw: String): String? {
            var trimmed = raw.trim()
            if (trimmed.startsWith("```")) {
                trimmed = trimmed.removePrefix("```json")
                    .removePrefix("```JSON")
                    .removePrefix("```")
                val endFence = trimmed.lastIndexOf("```")
                if (endFence >= 0) {
                    trimmed = trimmed.substring(0, endFence)
                }
                trimmed = trimmed.trim()
            }
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return trimmed.substring(start, end + 1)
        }
    }
}

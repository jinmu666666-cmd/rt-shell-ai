package com.rtshell.aiworkbench.ui

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.rtshell.aiworkbench.MainActivity
import com.rtshell.aiworkbench.terminal.ScreenControlRuntime
import com.rtshell.aiworkbench.terminal.ScreenControlState
import com.rtshell.aiworkbench.terminal.ScriptManager
import com.rtshell.aiworkbench.terminal.ShellExecutor
import com.rtshell.aiworkbench.terminal.ShellScriptItem
import com.rtshell.aiworkbench.terminal.TerminalLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

class FloatingConsoleService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var rootContainer: FrameLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var miniBallView: View? = null
    private var expandedPanelView: View? = null
    private var controlPillView: View? = null

    private var logTextView: TextView? = null
    private var logScrollView: ScrollView? = null
    private var scriptsRow: LinearLayout? = null
    private var statusDot: View? = null

    private var pillDot: View? = null
    private var pillLabel: TextView? = null
    private var pillStepBtn: TextView? = null
    private var pillStopBtn: TextView? = null

    private var collectJob: Job? = null
    private var isConsoleVisible = false
    private var isExpanded = false
    private var isPillVisible = false
    private var pillHasObservedRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!hasOverlayPermission(this)) {
            _isRunning.value = false
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (windowManager == null) {
            _isRunning.value = false
            stopSelf()
            return
        }
        _isRunning.value = true
        setupOverlayViews()
        startObservingState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasOverlayPermission(this)) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_CLOSE, ACTION_STOP_ALL -> {
                ScreenControlRuntime.requestStop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_CONTROL_PILL -> {
                isPillVisible = true
                pillHasObservedRunning = ScreenControlRuntime.state.value.isRunning
                syncVisibility()
            }
            ACTION_STOP_CONTROL_PILL -> {
                isPillVisible = false
                pillHasObservedRunning = false
                if (!isConsoleVisible) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                syncVisibility()
            }
            else -> {
                isConsoleVisible = true
                syncVisibility()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        serviceScope.cancel()
        rootContainer?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootContainer = null
        _isRunning.value = false
        super.onDestroy()
    }

    private fun syncVisibility() {
        if (isPillVisible && !isExpanded) {
            controlPillView?.visibility = View.VISIBLE
            miniBallView?.visibility = View.GONE
            expandedPanelView?.visibility = View.GONE
        } else if (isConsoleVisible) {
            controlPillView?.visibility = View.GONE
            miniBallView?.visibility = if (isExpanded) View.GONE else View.VISIBLE
            expandedPanelView?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        } else {
            controlPillView?.visibility = View.GONE
            miniBallView?.visibility = View.GONE
            expandedPanelView?.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupOverlayViews() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
        }
        layoutParams = params

        val container = FrameLayout(this)
        val ball = buildMiniBall()
        val panel = buildExpandedPanel().apply { visibility = View.GONE }
        val pill = buildControlPill().apply { visibility = View.GONE }

        miniBallView = ball
        expandedPanelView = panel
        controlPillView = pill

        container.addView(ball)
        container.addView(panel)
        container.addView(pill)

        rootContainer = container
        windowManager?.addView(container, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlPill(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#EB11161D"))
                setStroke(dp(1), Color.parseColor("#10B981"))
            }
            elevation = dp(8).toFloat()
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#10B981"))
            }
        }
        pillDot = dot

        val label = TextView(this).apply {
            text = "操控中 #0 · 点此暂停"
            setTextColor(Color.parseColor("#E6EDF3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        pillLabel = label

        val stepBtn = makePillButton("⏭ 单步", "#164E63", "#A5F3FC") {
            ScreenControlRuntime.confirmNextStep()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        pillStepBtn = stepBtn

        val stopBtn = makePillButton("✕ 结束", "#7F1D1D", "#FECACA") {
            ScreenControlRuntime.requestStop()
            Toast.makeText(this, "已终止屏幕操控", Toast.LENGTH_SHORT).show()
            isPillVisible = false
            if (!isConsoleVisible) stopSelf() else syncVisibility()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        pillStopBtn = stopBtn

        row.addView(dot)
        row.addView(label)
        row.addView(stepBtn)
        row.addView(stopBtn)

        // Single tap on capsule = PAUSE / RESUME (never terminates!)
        attachDragHandler(row, onClick = {
            ScreenControlRuntime.togglePause()
        })

        return row
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildMiniBall(): View {
        val size = dp(52)
        val ball = TextView(this).apply {
            text = ">_"
            setTextColor(Color.parseColor("#10B981"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E611161D"))
                setStroke(dp(2), Color.parseColor("#10B981"))
            }
            elevation = dp(6).toFloat()
            layoutParams = FrameLayout.LayoutParams(size, size)
        }
        attachDragHandler(ball, onClick = {
            isExpanded = true
            syncVisibility()
        })
        return ball
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildExpandedPanel(): View {
        val panelWidth = dp(320)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#EB090C10"))
                setStroke(dp(1), Color.parseColor("#26303D"))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(panelWidth, FrameLayout.LayoutParams.WRAP_CONTENT)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#10B981"))
            }
        }
        statusDot = dot

        val title = TextView(this).apply {
            text = "AI游戏脚本 悬浮台"
            setTextColor(Color.parseColor("#E6EDF3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val minBtn = makePillButton("最小化", "#1A222D", "#E6EDF3") {
            isExpanded = false
            syncVisibility()
        }
        val closeBtn = makePillButton("关闭", "#7F1D1D", "#FECACA") {
            isConsoleVisible = false
            isExpanded = false
            if (!isPillVisible) stopSelf() else syncVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }

        header.addView(dot)
        header.addView(title)
        header.addView(minBtn)
        header.addView(closeBtn)
        attachDragHandler(header, onClick = null)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(160)
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#CC11161D"))
                setStroke(dp(1), Color.parseColor("#1B232E"))
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val logTv = TextView(this).apply {
            text = "等待终端输出..."
            setTextColor(Color.parseColor("#C9D1D9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
        }
        scroll.addView(logTv)
        logScrollView = scroll
        logTextView = logTv

        val scriptsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val sRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scriptsScroll.addView(sRow)
        scriptsRow = sRow

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val stopBtn = makePillButton("停止", "#78350F", "#FDE68A") {
            shellExecutor?.stopCurrent()
        }
        val clearBtn = makePillButton("清空", "#1A222D", "#94A3B8").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        clearBtn.setOnClickListener { shellExecutor?.clear() }

        val aiBtn = makePillButton("日志发给 AI", "#064E3B", "#A7F3D0").apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = dp(6) }
        }
        aiBtn.setOnClickListener {
            onSendLogToAi?.invoke()
            bringMainAppToFront()
        }

        val openBtn = makePillButton("主界面", "#164E63", "#A5F3FC").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        openBtn.setOnClickListener { bringMainAppToFront() }

        actions.addView(stopBtn)
        actions.addView(clearBtn)
        actions.addView(aiBtn)
        actions.addView(openBtn)

        panel.addView(header)
        panel.addView(scroll)
        panel.addView(scriptsScroll)
        panel.addView(actions)

        return panel
    }

    private fun makePillButton(
        label: String,
        bgHex: String,
        fgHex: String,
        onClick: (() -> Unit)? = null
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            if (onClick != null) {
                setOnClickListener { onClick() }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragHandler(target: View, onClick: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        moved = true
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    rootContainer?.let { container ->
                        runCatching { windowManager?.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startObservingState() {
        collectJob?.cancel()
        collectJob = serviceScope.launch {
            launch {
                shellExecutor?.lines?.collect { lines -> updateTerminalLines(lines) }
            }
            launch {
                shellExecutor?.isRunning?.collect { running ->
                    val color = if (running) "#06B6D4" else "#10B981"
                    (statusDot?.background as? GradientDrawable)?.setColor(Color.parseColor(color))
                }
            }
            launch {
                scriptManager?.scripts?.collect { scripts -> updateScriptButtons(scripts) }
            }
            launch {
                ScreenControlRuntime.state.collect { state -> updateControlPill(state) }
            }
        }
    }

    private fun updateControlPill(state: ScreenControlState) {
        if (state.isRunning) {
            pillHasObservedRunning = true
        }
        if (!state.isRunning && isPillVisible && pillHasObservedRunning) {
            isPillVisible = false
            pillHasObservedRunning = false
            if (!isConsoleVisible) {
                stopSelf()
                return
            }
            syncVisibility()
            return
        }
        val paused = state.isPaused || state.waitingStepConfirm
        val strokeColor = if (paused) "#F59E0B" else "#10B981"
        (controlPillView?.background as? GradientDrawable)?.setStroke(dp(1), Color.parseColor(strokeColor))
        (pillDot?.background as? GradientDrawable)?.setColor(Color.parseColor(strokeColor))

        pillLabel?.text = if (paused) {
            when {
                state.statusMessage.contains("非目标软件") -> "非目标软件 · 已暂停"
                state.statusMessage.contains("重复") -> "重复保护 · 已暂停"
                else -> "已暂停 #${state.stepCount} · 点此继续"
            }
        } else {
            "操控中 #${state.stepCount} · 点此暂停"
        }
        pillStepBtn?.visibility = if (state.waitingStepConfirm) View.VISIBLE else View.GONE
        pillStopBtn?.visibility = if (paused) View.VISIBLE else View.GONE
    }

    private fun updateTerminalLines(lines: List<TerminalLine>) {
        val recent = lines.takeLast(40)
        val text = if (recent.isEmpty()) {
            "暂无终端输出"
        } else {
            recent.joinToString("\n") { line ->
                if (line.isError) "[ERR] ${line.text}" else line.text
            }
        }
        logTextView?.text = text
        logScrollView?.post { logScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateScriptButtons(scripts: List<ShellScriptItem>) {
        val row = scriptsRow ?: return
        row.removeAllViews()
        scripts.forEach { script ->
            val btn = makePillButton(script.title.take(14), "#1A222D", "#06B6D4") {
                val defaults = script.params.associate { it.name to it.defaultValue }
                shellExecutor?.runScript(File(script.filePath), defaults, envProvider?.invoke().orEmpty())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }
            row.addView(btn)
        }
    }

    private fun bringMainAppToFront() {
        onOpenMainApp?.invoke()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        const val ACTION_CLOSE = "com.rtshell.aiworkbench.action.CLOSE_FLOATING"
        const val ACTION_START_CONTROL_PILL = "com.rtshell.aiworkbench.action.START_CONTROL_PILL"
        const val ACTION_STOP_CONTROL_PILL = "com.rtshell.aiworkbench.action.STOP_CONTROL_PILL"
        const val ACTION_STOP_ALL = "com.rtshell.aiworkbench.action.STOP_ALL"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        var shellExecutor: ShellExecutor? = null

        @Volatile
        var scriptManager: ScriptManager? = null

        @Volatile
        var onSendLogToAi: (() -> Unit)? = null

        @Volatile
        var onOpenMainApp: (() -> Unit)? = null

        @Volatile
        var envProvider: (() -> Map<String, String>)? = null

        fun hasOverlayPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Settings.canDrawOverlays(context)
            } else {
                true
            }
        }

        fun start(context: Context): Boolean {
            if (!hasOverlayPermission(context)) return false
            context.startService(Intent(context, FloatingConsoleService::class.java))
            return true
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingConsoleService::class.java))
        }

        fun startControlPill(context: Context): Boolean {
            if (!hasOverlayPermission(context)) return false
            val intent = Intent(context, FloatingConsoleService::class.java).apply {
                action = ACTION_START_CONTROL_PILL
            }
            context.startService(intent)
            return true
        }

        fun stopControlPill(context: Context) {
            if (!_isRunning.value) return
            val intent = Intent(context, FloatingConsoleService::class.java).apply {
                action = ACTION_STOP_CONTROL_PILL
            }
            context.startService(intent)
        }
    }
}

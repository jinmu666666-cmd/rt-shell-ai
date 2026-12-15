package com.rtshell.aiworkbench.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.terminal.ScreenControlMode
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

private val PRESET_TASKS = listOf(
    "赢下比赛" to "赢下比赛",
    "界面异常巡检" to "检查当前屏幕是否存在布局错位、报错弹窗或无响应状态，并总结发现的问题。",
    "自动处理弹窗" to "识别当前屏幕上的权限或提示弹窗，点击合理的确认或关闭按钮直到进入主界面。",
    "自定义任务" to ""
)

@Composable
fun ScreenControlScreen(
    viewModel: WorkbenchViewModel,
    onRequestOverlayPermission: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.screenControlState.collectAsState()
    val providers by viewModel.repo.providers.collectAsState()
    val activeProviderId by viewModel.repo.activeProviderId.collectAsState()
    val activeProvider = remember(providers, activeProviderId) {
        providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    }
    val rootAvailable by viewModel.shellExecutor.rootAvailable.collectAsState()
    val taskSettings by viewModel.taskSettings.collectAsState()

    var goalInput by remember(taskSettings.defaultGoal) { mutableStateOf(state.goal.ifBlank { taskSettings.defaultGoal }) }
    var isObserveOnly by remember { mutableStateOf(state.mode == ScreenControlMode.OBSERVE_ONLY) }
    var stepConfirm by remember { mutableStateOf(state.mode == ScreenControlMode.STEP_CONFIRM) }
    var showAdvanced by remember { mutableStateOf(false) }
    var maxSteps by remember { mutableStateOf(15) }
    var intervalMs by remember { mutableLongStateOf(1500L) }
    var useVision by remember { mutableStateOf(true) }
    var useUiTree by remember { mutableStateOf(true) }
    var targetPackage by remember { mutableStateOf(state.targetPackage) }
    var targetAppName by remember { mutableStateOf(state.targetAppName) }
    var autoLaunchTarget by remember { mutableStateOf(state.autoLaunchTarget) }
    var restrictToTargetApp by remember { mutableStateOf(state.restrictToTargetApp) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Gradient Header Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(WorkbenchColors.AccentBannerGradient)
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.TouchApp,
                                contentDescription = null,
                                tint = WorkbenchColors.Cyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "AI 读屏与智能操控",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        val hasOverlay = FloatingConsoleService.hasOverlayPermission(context)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusDotPill(
                                label = if (rootAvailable == true) "ROOT" else "无ROOT",
                                color = if (rootAvailable == true) WorkbenchColors.Emerald else WorkbenchColors.Amber,
                                onClick = { viewModel.requestRootPermission(silentIfDenied = false) }
                            )
                            StatusDotPill(
                                label = if (hasOverlay) "悬浮胶囊就绪" else "需悬浮窗",
                                color = if (hasOverlay) WorkbenchColors.Cyan else WorkbenchColors.Amber,
                                onClick = onRequestOverlayPermission
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "当前模型: ${activeProvider?.name ?: "未配置"} / ${activeProvider?.selectedModel?.ifBlank { "未选" } ?: "-"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WorkbenchColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "分辨率: ${state.screenWidth}x${state.screenHeight}",
                            style = MaterialTheme.typography.labelSmall,
                            color = WorkbenchColors.Cyan
                        )
                        if (state.currentForegroundPackage.isNotBlank()) {
                            Text(
                                text = "前台: ${state.currentForegroundPackage}",
                                style = MaterialTheme.typography.labelSmall,
                                color = WorkbenchColors.Emerald,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Target App Binding Card
        item {
            Surface(
                color = WorkbenchColors.Surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Apps, contentDescription = null, tint = WorkbenchColors.Emerald, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text("目标读取软件", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (targetPackage.isBlank()) "不限定（当前前台）" else "$targetAppName ($targetPackage)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WorkbenchColors.Cyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { showAppPicker = true },
                            enabled = !state.isRunning,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("选择软件", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("启动时自动拉起目标软件", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = autoLaunchTarget,
                            onCheckedChange = { autoLaunchTarget = it },
                            enabled = !state.isRunning && targetPackage.isNotBlank()
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("仅在目标软件前台生效（切出自动保护暂停）", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = restrictToTargetApp,
                            onCheckedChange = { restrictToTargetApp = it },
                            enabled = !state.isRunning && targetPackage.isNotBlank()
                        )
                    }
                }
            }
        }

        // Simplified 2-Mode Cards + Step Confirm Switch
        item {
            Surface(
                color = WorkbenchColors.Surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("运行模式", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            false to ("全自动操控" to "读屏→AI决策→自动执行，点悬浮胶囊即暂停"),
                            true to ("只读观察" to "仅读屏分析与记录，绝不执行点击滑动")
                        ).forEach { (observe, pair) ->
                            val selected = isObserveOnly == observe
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) WorkbenchColors.EmeraldDim.copy(alpha = 0.55f) else WorkbenchColors.SurfaceElevated)
                                    .border(
                                        1.dp,
                                        if (selected) WorkbenchColors.Emerald else WorkbenchColors.Border,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable(enabled = !state.isRunning) { isObserveOnly = observe }
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = pair.first,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) WorkbenchColors.Emerald else WorkbenchColors.TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = pair.second,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WorkbenchColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (!isObserveOnly) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("单步确认（每步暂停等待放行）", style = MaterialTheme.typography.bodySmall)
                            Switch(
                                checked = stepConfirm,
                                onCheckedChange = { stepConfirm = it },
                                enabled = !state.isRunning
                            )
                        }
                    }
                }
            }
        }

        // Goal + Presets + Parameters
        item {
            Surface(
                color = WorkbenchColors.Surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("任务目标", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PRESET_TASKS.forEach { (title, prompt) ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(WorkbenchColors.SurfaceElevated)
                                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(6.dp))
                                    .clickable(enabled = !state.isRunning) { goalInput = prompt }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text(title, style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.Cyan)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = { goalInput = it },
                        placeholder = { Text("输入希望 AI 在屏幕上自动执行的任务...") },
                        textStyle = TerminalTextStyle,
                        minLines = 2,
                        maxLines = 4,
                        enabled = !state.isRunning,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WorkbenchColors.Emerald,
                            unfocusedBorderColor = WorkbenchColors.Border,
                            focusedContainerColor = WorkbenchColors.Background,
                            unfocusedContainerColor = WorkbenchColors.Background
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(WorkbenchColors.Background)
                            .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(8.dp))
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "高级选项（最大步数 $maxSteps · 间隔 ${intervalMs / 1000.0}s）",
                            style = MaterialTheme.typography.labelMedium,
                            color = WorkbenchColors.TextSecondary
                        )
                        Text(
                            text = if (showAdvanced) "收起" else "展开",
                            style = MaterialTheme.typography.labelSmall,
                            color = WorkbenchColors.Cyan
                        )
                    }

                    if (showAdvanced) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("最大步数", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(5, 10, 15, 30).forEach { count ->
                                    val sel = maxSteps == count
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (sel) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                                            .border(1.dp, if (sel) WorkbenchColors.Cyan else WorkbenchColors.Border, RoundedCornerShape(6.dp))
                                            .clickable(enabled = !state.isRunning) { maxSteps = count }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("$count", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("步间间隔", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1000L to "1.0s", 1500L to "1.5s", 3000L to "3.0s").forEach { (ms, label) ->
                                    val sel = intervalMs == ms
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (sel) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                                            .border(1.dp, if (sel) WorkbenchColors.Cyan else WorkbenchColors.Border, RoundedCornerShape(6.dp))
                                            .clickable(enabled = !state.isRunning) { intervalMs = ms }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(label, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("视觉截图 (screencap)", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = useVision, onCheckedChange = { useVision = it }, enabled = !state.isRunning)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("UI 控件树 (uiautomator)", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = useUiTree, onCheckedChange = { useUiTree = it }, enabled = !state.isRunning)
                        }
                    }

                    // Primary Start / Pause / Stop Row
                    if (!state.isRunning) {
                        Button(
                            onClick = {
                                val resolvedMode = when {
                                    isObserveOnly -> ScreenControlMode.OBSERVE_ONLY
                                    stepConfirm -> ScreenControlMode.STEP_CONFIRM
                                    else -> ScreenControlMode.AUTO_RUN
                                }
                                viewModel.startScreenControl(
                                    goal = goalInput,
                                    mode = resolvedMode,
                                    maxSteps = maxSteps,
                                    stepIntervalMs = intervalMs,
                                    useVision = useVision,
                                    useUiTree = useUiTree,
                                    targetPackage = targetPackage,
                                    targetAppName = targetAppName,
                                    autoLaunchTarget = autoLaunchTarget,
                                    restrictToTargetApp = restrictToTargetApp
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WorkbenchColors.Emerald,
                                contentColor = WorkbenchColors.Background
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("启动屏幕操控", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.togglePauseScreenControl() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.isPaused) WorkbenchColors.Emerald else WorkbenchColors.Amber,
                                    contentColor = WorkbenchColors.Background
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (state.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (state.isPaused) "继续" else "暂停")
                            }

                            if (state.waitingStepConfirm) {
                                Button(
                                    onClick = { viewModel.confirmNextScreenStep() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = WorkbenchColors.Cyan,
                                        contentColor = WorkbenchColors.Background
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("放行单步")
                                }
                            }

                            OutlinedButton(
                                onClick = { viewModel.stopScreenControl() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, tint = WorkbenchColors.Red, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("结束", color = WorkbenchColors.Red)
                            }
                        }
                    }
                }
            }
        }

        // Live Step Card
        item {
            Surface(
                color = WorkbenchColors.Surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        when {
                            state.waitingStepConfirm -> WorkbenchColors.Amber
                            state.isRunning && !state.isPaused -> WorkbenchColors.Emerald
                            else -> WorkbenchColors.Border
                        },
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "实时状态: ${state.statusMessage}",
                            style = MaterialTheme.typography.titleSmall,
                            color = when {
                                state.isPaused -> WorkbenchColors.Amber
                                state.isRunning -> WorkbenchColors.Emerald
                                else -> WorkbenchColors.TextPrimary
                            }
                        )
                        Text(
                            text = "步数 ${state.stepCount}/${state.maxSteps}",
                            style = MaterialTheme.typography.labelMedium,
                            color = WorkbenchColors.Cyan
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = { showReportDialog = viewModel.exportScreenControlReport() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("导出操控报告", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (state.lastThought.isNotBlank()) {
                        Text(
                            text = "AI 思考: ${state.lastThought}",
                            style = MaterialTheme.typography.bodySmall,
                            color = WorkbenchColors.TextPrimary
                        )
                    }
                    if (state.lastAction.isNotBlank()) {
                        Text(
                            text = "动作: ${state.lastAction}",
                            style = MaterialTheme.typography.labelSmall,
                            color = WorkbenchColors.Cyan
                        )
                    }

                    state.pendingAction?.let { pending ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(WorkbenchColors.AmberDim.copy(alpha = 0.35f))
                                .border(1.dp, WorkbenchColors.Amber.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text(
                                    text = "待确认单步: ${pending.action} (${pending.x}, ${pending.y}) ${pending.text}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = WorkbenchColors.Amber
                                )
                                if (pending.reason.isNotBlank()) {
                                    Text(
                                        text = pending.reason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WorkbenchColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Execution Logs
        items(state.logs.reversed()) { line ->
            Text(
                text = line,
                style = TerminalTextStyle,
                color = when {
                    line.contains("[错误]") || line.contains("终止") -> WorkbenchColors.Red
                    line.contains("暂停") -> WorkbenchColors.Amber
                    line.contains("Step") -> WorkbenchColors.Cyan
                    else -> WorkbenchColors.TextSecondary
                },
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            viewModel = viewModel,
            onSelect = { pkg, label ->
                targetPackage = pkg
                targetAppName = label
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false }
        )
    }

    showReportDialog?.let { md ->
        AlertDialog(
            onDismissRequest = { showReportDialog = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text("屏幕操控 Markdown 报告", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = md,
                    onValueChange = {},
                    readOnly = true,
                    textStyle = TerminalTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("screen_ctrl_report", md))
                    viewModel.showToast("已复制操控报告")
                    showReportDialog = null
                }) { Text("复制报告") }
            },
            dismissButton = {
                TextButton(onClick = { showReportDialog = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun AppPickerDialog(
    viewModel: WorkbenchViewModel,
    onSelect: (packageName: String, label: String) -> Unit,
    onDismiss: () -> Unit
) {
    var includeSystem by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }

    LaunchedEffect(includeSystem) {
        apps = viewModel.loadInstalledApps(includeSystem)
    }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WorkbenchColors.Surface,
        title = { Text("选择目标读取软件", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索应用名称或包名...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("包含系统应用", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = includeSystem, onCheckedChange = { includeSystem = it })
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(WorkbenchColors.EmeraldDim.copy(alpha = 0.4f))
                        .clickable { onSelect("", "不限定（当前前台）") }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("不限定（当前前台）", style = MaterialTheme.typography.labelMedium, color = WorkbenchColors.Emerald)
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(WorkbenchColors.Background)
                                .clickable { onSelect(app.packageName, app.label) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(app.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.TextMuted)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualPkg,
                        onValueChange = { manualPkg = it },
                        placeholder = { Text("手动输入包名") },
                        singleLine = true,
                        textStyle = TerminalTextStyle,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val pkg = manualPkg.trim()
                            if (pkg.isNotEmpty()) onSelect(pkg, pkg)
                        }
                    ) { Text("确定") }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun StatusDotPill(
    label: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(WorkbenchColors.SurfaceElevated)
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

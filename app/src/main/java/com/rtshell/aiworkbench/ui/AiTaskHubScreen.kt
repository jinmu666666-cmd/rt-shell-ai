package com.rtshell.aiworkbench.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

private val QUICK_GOALS = listOf("赢下比赛", "巡检界面异常", "分析崩溃日志", "检查设备环境")

@Composable
fun AiTaskHubScreen(
    viewModel: WorkbenchViewModel,
    onRequestOverlayPermission: () -> Unit
) {
    val subTab by viewModel.aiTaskSubTab.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background)
    ) {
        // 3-segment top pill switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WorkbenchColors.Surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("目标 · 控脚本", "读屏操控", "自由对话").forEachIndexed { idx, label ->
                val selected = subTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) WorkbenchColors.EmeraldDim else WorkbenchColors.SurfaceElevated)
                        .border(
                            1.dp,
                            if (selected) WorkbenchColors.Emerald else WorkbenchColors.Border,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { viewModel.selectAiTaskSubTab(idx) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        when (subTab) {
            0 -> ScriptAgentGoalPanel(viewModel)
            1 -> ScreenControlScreen(viewModel, onRequestOverlayPermission)
            else -> AiChatScreen(viewModel)
        }
    }
}

@Composable
private fun ScriptAgentGoalPanel(viewModel: WorkbenchViewModel) {
    val taskSettings by viewModel.taskSettings.collectAsState()
    val agentState by viewModel.scriptAgentState.collectAsState()
    val scripts by viewModel.scriptManager.scripts.collectAsState()
    val trainingRecords by viewModel.trainingRecords.collectAsState()
    val providers by viewModel.repo.providers.collectAsState()
    val activeProviderId by viewModel.repo.activeProviderId.collectAsState()
    val activeProvider = remember(providers, activeProviderId) {
        providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    }

    val allowedScripts = remember(scripts, taskSettings.aiAllowedScripts) {
        scripts.filter { it.fileName in taskSettings.aiAllowedScripts }
    }

    var goalInput by remember(taskSettings.defaultGoal) {
        mutableStateOf(agentState.goal.ifBlank { taskSettings.defaultGoal })
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(WorkbenchColors.AccentBannerGradient)
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = WorkbenchColors.Emerald, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("AI 目标驱动 · 脚本控制台", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "模型: ${activeProvider?.name ?: "未配置"} / ${activeProvider?.selectedModel ?: "-"} · 训练样本: ${trainingRecords.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WorkbenchColors.TextSecondary
                    )
                }
            }
        }

        // Goal Card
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
                        Text("任务目标（默认：${taskSettings.defaultGoal}）", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(
                            onClick = { viewModel.updateDefaultGoal(goalInput) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text("设为默认", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QUICK_GOALS.forEach { g ->
                            val sel = goalInput == g
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (sel) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                                    .border(1.dp, if (sel) WorkbenchColors.Cyan else WorkbenchColors.Border, RoundedCornerShape(6.dp))
                                    .clickable(enabled = !agentState.isRunning) { goalInput = g }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(g, style = MaterialTheme.typography.labelSmall, color = if (sel) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = { goalInput = it },
                        placeholder = { Text("输入任务目标，例如：赢下比赛") },
                        textStyle = TerminalTextStyle,
                        minLines = 2,
                        maxLines = 3,
                        enabled = !agentState.isRunning,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WorkbenchColors.Emerald,
                            unfocusedBorderColor = WorkbenchColors.Border,
                            focusedContainerColor = WorkbenchColors.Background,
                            unfocusedContainerColor = WorkbenchColors.Background
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "已开放给 AI 的脚本: ${allowedScripts.size} 个",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (allowedScripts.isNotEmpty()) WorkbenchColors.Emerald else WorkbenchColors.Amber
                        )
                        OutlinedButton(
                            onClick = {
                                viewModel.selectTab(1)
                                viewModel.selectTerminalSubTab(0)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text("去开关 SH 脚本", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (!agentState.isRunning) {
                        Button(
                            onClick = { viewModel.startScriptAgent(goalInput) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WorkbenchColors.Emerald,
                                contentColor = WorkbenchColors.Background
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("开始执行目标", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { viewModel.stopScriptAgent() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WorkbenchColors.Red,
                                contentColor = WorkbenchColors.TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("停止执行 (${agentState.statusMessage})")
                        }
                    }
                }
            }
        }

        // Status & Final Summary
        if (agentState.finalSummary.isNotBlank() || agentState.statusMessage != "待机") {
            item {
                Surface(
                    color = WorkbenchColors.Surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(10.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("执行状态: ${agentState.statusMessage}", style = MaterialTheme.typography.labelMedium, color = WorkbenchColors.Cyan)
                        if (agentState.finalSummary.isNotBlank()) {
                            Text(agentState.finalSummary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Step cards
        items(agentState.steps) { step ->
            Surface(
                color = WorkbenchColors.Surface,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(10.dp))
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "#${step.step} · ${step.action} ${step.scriptName.ifBlank { step.filePath }}",
                        style = MaterialTheme.typography.labelMedium,
                        color = WorkbenchColors.Emerald
                    )
                    if (step.thought.isNotBlank()) {
                        Text(step.thought, style = MaterialTheme.typography.bodySmall, color = WorkbenchColors.TextSecondary)
                    }
                    if (step.outputSummary.isNotBlank()) {
                        Text(step.outputSummary, style = TerminalTextStyle, color = WorkbenchColors.TextPrimary)
                    }
                }
            }
        }
    }
}

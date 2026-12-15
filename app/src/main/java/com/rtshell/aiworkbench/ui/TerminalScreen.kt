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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rtshell.aiworkbench.terminal.ShellMode
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

@Composable
fun TerminalScreen(
    viewModel: WorkbenchViewModel,
    onRequestOverlayPermission: () -> Unit
) {
    val context = LocalContext.current
    val lines by viewModel.shellExecutor.lines.collectAsState()
    val isRunning by viewModel.shellExecutor.isRunning.collectAsState()
    val shellMode by viewModel.shellExecutor.shellMode.collectAsState()
    val rootAvailable by viewModel.shellExecutor.rootAvailable.collectAsState()
    val lastExitCode by viewModel.shellExecutor.lastExitCode.collectAsState()

    val providers by viewModel.repo.providers.collectAsState()
    val activeProviderId by viewModel.repo.activeProviderId.collectAsState()
    val activeProvider = remember(providers, activeProviderId) {
        providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    }
    val proxyRunning by viewModel.proxyServer.isRunning.collectAsState()
    val proxySettings by viewModel.repo.proxySettings.collectAsState()
    val floatingRunning by FloatingConsoleService.isRunning.collectAsState()

    var commandInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background)
    ) {
        // Top Status & Mode Bar
        Surface(
            color = WorkbenchColors.Surface,
            modifier = Modifier
                .fillMaxWidth()
                .background(WorkbenchColors.HeaderGradient)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Root su / sh toggle pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(WorkbenchColors.SurfaceElevated)
                            .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(8.dp))
                    ) {
                        val isSu = shellMode == ShellMode.ROOT_SU
                        Box(
                            modifier = Modifier
                                .clickable { viewModel.setShellMode(ShellMode.ROOT_SU) }
                                .background(if (isSu) WorkbenchColors.EmeraldDim else WorkbenchColors.SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "su (Root)",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSu) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clickable { viewModel.setShellMode(ShellMode.STANDARD_SH) }
                                .background(if (!isSu) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "sh",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (!isSu) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary
                            )
                        }
                    }

                    // Prominent Root status badge / request button
                    val rootColor = when (rootAvailable) {
                        true -> WorkbenchColors.Emerald
                        false -> WorkbenchColors.Amber
                        null -> WorkbenchColors.TextSecondary
                    }
                    val rootBg = when (rootAvailable) {
                        true -> WorkbenchColors.EmeraldDim.copy(alpha = 0.5f)
                        false -> WorkbenchColors.AmberDim.copy(alpha = 0.5f)
                        null -> WorkbenchColors.SurfaceElevated
                    }
                    val rootLabel = when (rootAvailable) {
                        true -> "ROOT 已授权"
                        false -> "申请 Root 权限"
                        null -> "检测 Root..."
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(rootBg)
                            .border(1.dp, rootColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .clickable { viewModel.requestRootPermission(silentIfDenied = false) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = rootColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = rootLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = rootColor
                        )
                    }

                    // Proxy status pill
                    val proxyColor = if (proxyRunning) WorkbenchColors.Cyan else WorkbenchColors.TextMuted
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(WorkbenchColors.SurfaceElevated)
                            .border(1.dp, proxyColor.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .clickable { viewModel.selectTab(4) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(proxyColor)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (proxyRunning) "127.0.0.1:${proxySettings.port}" else "代理未启动",
                            style = MaterialTheme.typography.labelMedium,
                            color = proxyColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Second row: Active AI pill + quick actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val keyLabel = activeProvider?.keys
                        ?.firstOrNull { it.id == activeProvider.activeKeyId }?.label
                        ?: activeProvider?.keys?.firstOrNull()?.label
                        ?: "无Key"
                    val aiSummary = if (activeProvider != null) {
                        "${activeProvider.name} · ${activeProvider.selectedModel.ifBlank { "未选模型" }} · $keyLabel"
                    } else {
                        "未配置 AI Provider"
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(WorkbenchColors.SurfaceElevated)
                            .clickable { viewModel.selectTab(4) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "AI: $aiSummary",
                            style = MaterialTheme.typography.labelSmall,
                            color = WorkbenchColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Floating Console toggle
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (floatingRunning) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                            .border(
                                1.dp,
                                if (floatingRunning) WorkbenchColors.Cyan else WorkbenchColors.Border,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable {
                                if (floatingRunning) {
                                    FloatingConsoleService.stop(context)
                                } else if (!FloatingConsoleService.start(context)) {
                                    onRequestOverlayPermission()
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.PictureInPictureAlt,
                            contentDescription = "悬浮台",
                            tint = if (floatingRunning) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (floatingRunning) "悬浮台开" else "悬浮台",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (floatingRunning) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary
                        )
                    }
                }
            }
        }

        // Terminal Output Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(WorkbenchColors.Background)
        ) {
            if (lines.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "AI游戏脚本 · Root 终端",
                        style = TerminalTextStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        color = WorkbenchColors.Emerald
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "工作目录: ${viewModel.workDir.absolutePath}\n已自动注入 AI_PROXY_URL / WORK_DIR / SCRIPTS_DIR",
                        style = MaterialTheme.typography.labelSmall,
                        color = WorkbenchColors.TextMuted
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    items(lines, key = { it.id }) { line ->
                        val lineColor = when {
                            line.isError -> WorkbenchColors.Red
                            line.text.startsWith("$ ") -> WorkbenchColors.Emerald
                            line.text.startsWith("[Exit ") || line.text.startsWith("[") -> WorkbenchColors.Cyan
                            else -> WorkbenchColors.TextPrimary
                        }
                        val timeFmt = remember(line.timestamp) {
                            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                                .format(java.util.Date(line.timestamp))
                        }
                        Row(modifier = Modifier.padding(vertical = 1.dp)) {
                            Text(
                                text = "$timeFmt ",
                                style = TerminalTextStyle.copy(fontSize = 10.sp),
                                color = WorkbenchColors.TextMuted
                            )
                            Text(
                                text = line.text,
                                style = TerminalTextStyle,
                                color = lineColor
                            )
                        }
                    }
                }
            }

            if (lastExitCode != null && !isRunning) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(WorkbenchColors.Surface.copy(alpha = 0.9f))
                        .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    val code = lastExitCode ?: 0
                    Text(
                        text = "exit $code",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (code == 0) WorkbenchColors.Emerald else WorkbenchColors.Red
                    )
                }
            }
        }

        // Action Toolbar + Command Input
        Surface(
            color = WorkbenchColors.Surface,
            modifier = Modifier
                .fillMaxWidth()
                .background(WorkbenchColors.HeaderGradient)
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.sendTerminalLogToAi() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WorkbenchColors.EmeraldDim,
                            contentColor = WorkbenchColors.Emerald
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("日志发给 AI 分析", style = MaterialTheme.typography.labelMedium)
                    }

                    if (isRunning) {
                        Button(
                            onClick = { viewModel.stopShell() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WorkbenchColors.RedDim,
                                contentColor = WorkbenchColors.Red
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("停止", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    IconButton(
                        onClick = {
                            val text = viewModel.shellExecutor.exportOutputText()
                            if (text.isNotBlank()) {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("rt_shell_log", text))
                                viewModel.showToast("已复制终端输出")
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "复制",
                            tint = WorkbenchColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = { viewModel.clearTerminal() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "清空",
                            tint = WorkbenchColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = commandInput,
                        onValueChange = { commandInput = it },
                        placeholder = {
                            Text(
                                text = if (isRunning) "向运行中进程发送输入..." else "输入 Shell 命令 (如 id, ls, getenforce)...",
                                style = TerminalTextStyle,
                                color = WorkbenchColors.TextMuted
                            )
                        },
                        textStyle = TerminalTextStyle,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val cmd = commandInput
                            if (cmd.isNotBlank()) {
                                if (isRunning) viewModel.sendShellInput(cmd) else viewModel.runShellCommand(cmd)
                                commandInput = ""
                            }
                        }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WorkbenchColors.Emerald,
                            unfocusedBorderColor = WorkbenchColors.Border,
                            focusedContainerColor = WorkbenchColors.Background,
                            unfocusedContainerColor = WorkbenchColors.Background,
                            cursorColor = WorkbenchColors.Emerald
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val cmd = commandInput
                            if (cmd.isNotBlank()) {
                                if (isRunning) viewModel.sendShellInput(cmd) else viewModel.runShellCommand(cmd)
                                commandInput = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WorkbenchColors.Emerald,
                            contentColor = WorkbenchColors.Background
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "执行", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.data.ChatMessage
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors

@Composable
fun AiChatScreen(viewModel: WorkbenchViewModel) {
    val context = LocalContext.current
    val providers by viewModel.repo.providers.collectAsState()
    val activeProviderId by viewModel.repo.activeProviderId.collectAsState()
    val activeProvider = remember(providers, activeProviderId) {
        providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    }

    val sessions by viewModel.repo.sessions.collectAsState()
    val activeSessionId by viewModel.repo.activeSessionId.collectAsState()
    val activeSession = remember(sessions, activeSessionId) {
        sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()
    }

    val templates by viewModel.repo.promptTemplates.collectAsState()
    val selectedTemplateId by viewModel.selectedTemplateId.collectAsState()
    val activeTemplate = remember(templates, selectedTemplateId) {
        templates.firstOrNull { it.id == selectedTemplateId } ?: templates.firstOrNull()
    }

    val jsonMode by viewModel.jsonMode.collectAsState()
    val isStreaming by viewModel.isStreaming.collectAsState()
    val streamingText by viewModel.streamingText.collectAsState()
    val chatError by viewModel.chatError.collectAsState()

    var inputPrompt by remember { mutableStateOf("") }
    var showMarkdownDialog by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val messageCount = activeSession?.messages?.size ?: 0
    LaunchedEffect(messageCount, streamingText.length) {
        val targetIdx = if (isStreaming) messageCount else (messageCount - 1).coerceAtLeast(0)
        if (messageCount > 0 || isStreaming) {
            listState.animateScrollToItem(targetIdx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background)
    ) {
        // Top Switcher Bar: Provider / Model / Key / Template / JSON
        Surface(color = WorkbenchColors.Surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Provider selector
                    var showProviderMenu by remember { mutableStateOf(false) }
                    Box {
                        SwitcherChip(
                            label = "Provider",
                            value = activeProvider?.name ?: "无",
                            accentColor = WorkbenchColors.Emerald,
                            onClick = { showProviderMenu = true }
                        )
                        DropdownMenu(
                            expanded = showProviderMenu,
                            onDismissRequest = { showProviderMenu = false }
                        ) {
                            providers.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text("${p.name} (${p.protocol.name})") },
                                    onClick = {
                                        viewModel.repo.selectProvider(p.id)
                                        showProviderMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Model selector
                    var showModelMenu by remember { mutableStateOf(false) }
                    Box {
                        SwitcherChip(
                            label = "Model",
                            value = activeProvider?.selectedModel?.ifBlank { "未选" } ?: "无",
                            accentColor = WorkbenchColors.Cyan,
                            onClick = { showModelMenu = true }
                        )
                        DropdownMenu(
                            expanded = showModelMenu,
                            onDismissRequest = { showModelMenu = false }
                        ) {
                            activeProvider?.models?.forEach { model ->
                                DropdownMenuItem(
                                    text = { Text(model) },
                                    onClick = {
                                        viewModel.repo.selectModel(activeProvider.id, model)
                                        showModelMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Active Key selector
                    var showKeyMenu by remember { mutableStateOf(false) }
                    val activeKey = activeProvider?.keys?.firstOrNull { it.id == activeProvider.activeKeyId }
                        ?: activeProvider?.keys?.firstOrNull()
                    Box {
                        SwitcherChip(
                            label = "Key",
                            value = activeKey?.label ?: "未配置",
                            accentColor = WorkbenchColors.Amber,
                            onClick = { showKeyMenu = true }
                        )
                        DropdownMenu(
                            expanded = showKeyMenu,
                            onDismissRequest = { showKeyMenu = false }
                        ) {
                            activeProvider?.keys?.forEach { key ->
                                DropdownMenuItem(
                                    text = { Text("${key.label} (${key.lastStatus})") },
                                    onClick = {
                                        viewModel.repo.setActiveKey(activeProvider.id, key.id)
                                        showKeyMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Second row: Template, JSON mode, Session & Export
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var showTemplateMenu by remember { mutableStateOf(false) }
                    Box {
                        SwitcherChip(
                            label = "模板",
                            value = activeTemplate?.name ?: "通用助手",
                            accentColor = WorkbenchColors.Emerald,
                            onClick = { showTemplateMenu = true }
                        )
                        DropdownMenu(
                            expanded = showTemplateMenu,
                            onDismissRequest = { showTemplateMenu = false }
                        ) {
                            templates.forEach { tpl ->
                                DropdownMenuItem(
                                    text = { Text("[${tpl.category}] ${tpl.name}") },
                                    onClick = {
                                        viewModel.selectTemplate(tpl.id)
                                        showTemplateMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // JSON mode toggle pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (jsonMode) WorkbenchColors.CyanDim else WorkbenchColors.SurfaceElevated)
                            .border(
                                1.dp,
                                if (jsonMode) WorkbenchColors.Cyan else WorkbenchColors.Border,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable { viewModel.setJsonMode(!jsonMode) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (jsonMode) "JSON: ON" else "JSON: OFF",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (jsonMode) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary
                        )
                    }

                    // Session selector
                    var showSessionMenu by remember { mutableStateOf(false) }
                    Box {
                        SwitcherChip(
                            label = "会话",
                            value = activeSession?.title?.take(12) ?: "新会话",
                            accentColor = WorkbenchColors.TextPrimary,
                            onClick = { showSessionMenu = true }
                        )
                        DropdownMenu(
                            expanded = showSessionMenu,
                            onDismissRequest = { showSessionMenu = false }
                        ) {
                            sessions.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text("${s.title} (${s.messages.size})") },
                                    onClick = {
                                        viewModel.repo.selectSession(s.id)
                                        showSessionMenu = false
                                    }
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { viewModel.repo.createSession() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "新会话", tint = WorkbenchColors.Emerald, modifier = Modifier.size(18.dp))
                    }

                    IconButton(
                        onClick = {
                            val md = viewModel.exportActiveSessionMarkdown()
                            if (md.isNotBlank()) {
                                showMarkdownDialog = md
                            } else {
                                viewModel.showToast("当前会话为空")
                            }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Description, contentDescription = "导出Markdown", tint = WorkbenchColors.Cyan, modifier = Modifier.size(18.dp))
                    }

                    IconButton(
                        onClick = {
                            activeSession?.let { viewModel.repo.deleteSession(it.id) }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "删除会话", tint = WorkbenchColors.Red, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }

        // Messages List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val msgs = activeSession?.messages.orEmpty()
            if (msgs.isEmpty() && !isStreaming) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "输入调试问题，或从终端一键发送日志分析",
                            style = MaterialTheme.typography.bodySmall,
                            color = WorkbenchColors.TextMuted
                        )
                    }
                }
            }
            items(msgs, key = { it.id }) { msg ->
                ChatMessageCard(
                    msg = msg,
                    onCopy = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ai_msg", msg.content))
                        viewModel.showToast("已复制消息内容")
                    }
                )
            }
            if (isStreaming) {
                item {
                    Surface(
                        color = WorkbenchColors.Surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, WorkbenchColors.Emerald.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Assistant · 流式输出中...",
                                style = MaterialTheme.typography.labelSmall,
                                color = WorkbenchColors.Emerald
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = streamingText.ifBlank { "等待首字响应 (TTFT)..." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = WorkbenchColors.TextPrimary
                            )
                        }
                    }
                }
            }
        }

        if (!chatError.isNullOrBlank()) {
            Surface(
                color = WorkbenchColors.RedDim.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = chatError.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = WorkbenchColors.Red,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // Bottom Input Bar
        Surface(color = WorkbenchColors.Surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputPrompt,
                    onValueChange = { inputPrompt = it },
                    placeholder = {
                        Text(
                            "向 ${activeProvider?.name ?: "AI"} 提问...",
                            style = MaterialTheme.typography.bodySmall,
                            color = WorkbenchColors.TextMuted
                        )
                    },
                    textStyle = TerminalTextStyle,
                    maxLines = 4,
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
                if (isStreaming) {
                    Button(
                        onClick = { viewModel.stopChatStreaming() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WorkbenchColors.RedDim,
                            contentColor = WorkbenchColors.Red
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "停止", modifier = Modifier.size(18.dp))
                    }
                } else {
                    Button(
                        onClick = {
                            val text = inputPrompt
                            if (text.isNotBlank()) {
                                viewModel.sendChatMessage(text)
                                inputPrompt = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WorkbenchColors.Emerald,
                            contentColor = WorkbenchColors.Background
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "发送", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    showMarkdownDialog?.let { md ->
        AlertDialog(
            onDismissRequest = { showMarkdownDialog = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text("Markdown 调试报告", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = md,
                    onValueChange = {},
                    readOnly = true,
                    textStyle = TerminalTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ai_report_md", md))
                    viewModel.showToast("已复制 Markdown 报告")
                    showMarkdownDialog = null
                }) {
                    Text("复制报告")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMarkdownDialog = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun SwitcherChip(
    label: String,
    value: String,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(WorkbenchColors.SurfaceElevated)
            .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            color = WorkbenchColors.TextMuted
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ChatMessageCard(
    msg: ChatMessage,
    onCopy: () -> Unit
) {
    val isUser = msg.role == "user"
    val borderColor = if (isUser) WorkbenchColors.Cyan.copy(alpha = 0.4f) else WorkbenchColors.Border
    val bgColor = if (isUser) WorkbenchColors.SurfaceHighlight else WorkbenchColors.Surface

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isUser) "USER" else "ASSISTANT · ${msg.providerName} (${msg.modelName})",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isUser) WorkbenchColors.Cyan else WorkbenchColors.Emerald,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onCopy, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "复制",
                        tint = WorkbenchColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = msg.content,
                style = MaterialTheme.typography.bodyMedium,
                color = WorkbenchColors.TextPrimary
            )

            if (!isUser && (msg.latencyMs > 0L || msg.ttftMs > 0L || msg.completionTokens > 0)) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    MetricBadge("TTFT ${msg.ttftMs}ms", WorkbenchColors.Cyan)
                    MetricBadge("总耗时 ${msg.latencyMs}ms", WorkbenchColors.Emerald)
                    MetricBadge("Tokens ${msg.promptTokens}+${msg.completionTokens}", WorkbenchColors.Amber)
                }
            }
        }
    }
}

@Composable
private fun MetricBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(WorkbenchColors.Background)
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.rtshell.aiworkbench.ai.AnthropicAdapter
import com.rtshell.aiworkbench.ai.OpenAiAdapter
import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ApiProtocol
import com.rtshell.aiworkbench.data.SecretMasker
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors
import java.util.UUID

@Composable
fun ApiConfigScreen(
    viewModel: WorkbenchViewModel,
    onRequestPermission: (PermissionId) -> Unit = {}
) {
    val context = LocalContext.current
    val providers by viewModel.repo.providers.collectAsState()
    val activeProviderId by viewModel.repo.activeProviderId.collectAsState()
    val activeProvider = remember(providers, activeProviderId) {
        providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    }

    val testingId by viewModel.testingProviderId.collectAsState()
    val fetchingId by viewModel.fetchingModelsProviderId.collectAsState()
    val connResults by viewModel.connectionResults.collectAsState()
    val proxySettings by viewModel.repo.proxySettings.collectAsState()
    val proxyRunning by viewModel.proxyServer.isRunning.collectAsState()
    val requestLogs by viewModel.repo.requestLogs.collectAsState()
    val permissionItems by viewModel.permissionItems.collectAsState()
    val taskSettings by viewModel.taskSettings.collectAsState()
    val trainingRecords by viewModel.trainingRecords.collectAsState()
    var defaultGoalDraft by remember(taskSettings.defaultGoal) { mutableStateOf(taskSettings.defaultGoal) }

    var editingProvider by remember { mutableStateOf<AiProviderConfig?>(null) }
    var isNewProvider by remember { mutableStateOf(false) }
    var editingKeyPair by remember { mutableStateOf<Pair<String, ApiKeyEntry?>?>(null) }
    var showAddModelDialog by remember { mutableStateOf<AiProviderConfig?>(null) }
    var showBackupDialog by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Provider Selector + CRUD
        item {
            SectionCard(title = "AI Provider 配置") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    providers.forEach { p ->
                        val selected = p.id == activeProvider?.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) WorkbenchColors.EmeraldDim else WorkbenchColors.SurfaceElevated)
                                .border(
                                    1.dp,
                                    if (selected) WorkbenchColors.Emerald else WorkbenchColors.Border,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { viewModel.repo.selectProvider(p.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = p.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            isNewProvider = true
                            editingProvider = AiProviderConfig(
                                id = "custom-${UUID.randomUUID().toString().take(8)}",
                                name = "自定义 Provider",
                                protocol = ApiProtocol.OPENAI,
                                baseUrl = "https://api.openai.com/v1",
                                models = listOf("gpt-4o-mini"),
                                selectedModel = "gpt-4o-mini"
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("新增", style = MaterialTheme.typography.labelMedium)
                    }
                }

                activeProvider?.let { p ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "协议: ${p.protocol.name} | Endpoint: ${if (p.protocol == ApiProtocol.LOCAL_GGUF_SLOT) p.localModelPath else p.baseUrl}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WorkbenchColors.Cyan
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                isNewProvider = false
                                editingProvider = p
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("编辑", style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = { viewModel.testProviderConnection(p) },
                            enabled = testingId != p.id,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WorkbenchColors.Emerald,
                                contentColor = WorkbenchColors.Background
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(if (testingId == p.id) "测试中..." else "测试连接", style = MaterialTheme.typography.labelMedium)
                        }
                        if (!p.isBuiltIn) {
                            IconButton(
                                onClick = { viewModel.repo.deleteProvider(p.id) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", tint = WorkbenchColors.Red)
                            }
                        }
                    }

                    connResults[p.id]?.let { res ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${if (res.ok) "✓" else "✕"} ${res.message} (${res.latencyMs}ms, HTTP ${res.statusCode})",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (res.ok) WorkbenchColors.Emerald else WorkbenchColors.Red
                        )
                    }
                }
            }
        }

        // 2. Multi-Key Manager
        activeProvider?.let { p ->
            item {
                SectionCard(title = "多 API Key 管理 (${p.keys.size})") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("自动故障转移 (401/429/5xx)", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = p.autoFailover,
                            onCheckedChange = { enabled ->
                                viewModel.repo.upsertProvider(p.copy(autoFailover = enabled))
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    p.keys.forEach { key ->
                        val isActive = key.id == p.activeKeyId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(WorkbenchColors.Background)
                                .border(
                                    1.dp,
                                    if (isActive) WorkbenchColors.Emerald else WorkbenchColors.BorderSubtle,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { viewModel.repo.setActiveKey(p.id, key.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isActive) Icons.Default.CheckCircle else Icons.Default.VpnKey,
                                contentDescription = null,
                                tint = if (isActive) WorkbenchColors.Emerald else WorkbenchColors.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(key.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${SecretMasker.mask(key.secret)} · ${key.lastStatus} ${if (key.lastLatencyMs > 0) "${key.lastLatencyMs}ms" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WorkbenchColors.TextMuted
                                )
                            }
                            IconButton(
                                onClick = { editingKeyPair = p.id to key },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "编辑", tint = WorkbenchColors.Cyan, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { viewModel.repo.deleteKey(p.id, key.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", tint = WorkbenchColors.Red, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { editingKeyPair = p.id to null },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加 API Key")
                    }
                }
            }

            // 3. Models List + Fetch /models + Manual Add
            item {
                SectionCard(title = "模型列表 (${p.models.size})") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.fetchProviderModels(p) },
                            enabled = fetchingId != p.id
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (fetchingId == p.id) "刷新中..." else "刷新模型列表", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(onClick = { showAddModelDialog = p }) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("手动添加模型", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        p.models.forEach { model ->
                            val selected = model == p.selectedModel
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) WorkbenchColors.CyanDim else WorkbenchColors.Background)
                                    .border(
                                        1.dp,
                                        if (selected) WorkbenchColors.Cyan else WorkbenchColors.Border,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .clickable { viewModel.repo.selectModel(p.id, model) }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = model,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Local 127.0.0.1 Proxy Settings + Live Request Log
        item {
            var portText by remember(proxySettings.port) { mutableStateOf(proxySettings.port.toString()) }
            var tokenText by remember(proxySettings.localToken) { mutableStateOf(proxySettings.localToken) }

            SectionCard(title = "本地 127.0.0.1 OpenAI 兼容代理") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (proxyRunning) "运行中: http://127.0.0.1:${proxySettings.port}" else "已停止",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (proxyRunning) WorkbenchColors.Emerald else WorkbenchColors.TextMuted
                    )
                    Switch(
                        checked = proxySettings.enabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateProxySettings(proxySettings.copy(enabled = enabled))
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it },
                        label = { Text("端口") },
                        singleLine = true,
                        textStyle = TerminalTextStyle,
                        modifier = Modifier.width(100.dp)
                    )
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        label = { Text("可选本地 Token") },
                        singleLine = true,
                        textStyle = TerminalTextStyle,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val port = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 18080
                            viewModel.updateProxySettings(
                                proxySettings.copy(
                                    port = port,
                                    localToken = tokenText.trim(),
                                    requireToken = tokenText.isNotBlank()
                                )
                            )
                        }
                    ) {
                        Text("应用")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("实时请求与延迟日志 (${requestLogs.size})", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { viewModel.repo.clearRequestLogs() }) {
                        Text("清空日志")
                    }
                }
                requestLogs.take(8).forEach { log ->
                    Text(
                        text = "[${log.source}] ${log.providerName}/${log.model} HTTP ${log.statusCode} · ${log.latencyMs}ms" +
                            (log.error?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (log.statusCode in 200..299) WorkbenchColors.Emerald else WorkbenchColors.Red,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        // 5. Config Backup & Import
        item {
            SectionCard(title = "配置备份与导入") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showBackupDialog = viewModel.repo.exportBackupJson(includeSecrets = false) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导出脱敏备份", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showBackupDialog = viewModel.repo.exportBackupJson(includeSecrets = true) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导出完整备份", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = { showImportDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入 JSON", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // 6. Default Goal & JSONL Training Data Card
        item {
            SectionCard(title = "默认目标与训练数据") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = defaultGoalDraft,
                        onValueChange = { defaultGoalDraft = it },
                        label = { Text("默认任务目标") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { viewModel.updateDefaultGoal(defaultGoalDraft) }) {
                        Text("保存")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("自动录制 JSONL 训练样本 (当前 ${trainingRecords.size} 条)", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = taskSettings.recordTrainingData,
                        onCheckedChange = { viewModel.setRecordTrainingData(it) }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val file = viewModel.exportTrainingJsonlToFile()
                            viewModel.showToast("已导出 ${trainingRecords.size} 条样本到: ${file.absolutePath}")
                        },
                        enabled = trainingRecords.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导出 JSONL 训练集", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { viewModel.clearTrainingRecords() },
                        enabled = trainingRecords.isNotEmpty()
                    ) {
                        Text("清空", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // 7. Permission Management Center
        item {
            val essential = permissionItems.filter { it.category == PermissionCategory.ESSENTIAL }
            val optional = permissionItems.filter { it.category == PermissionCategory.OPTIONAL }
            SectionCard(title = "权限管理中心") {
                Text("必要权限 (${essential.count { it.granted }}/${essential.size})", style = MaterialTheme.typography.labelMedium, color = WorkbenchColors.Emerald)
                Spacer(modifier = Modifier.height(6.dp))
                essential.forEach { item ->
                    PermissionRow(item = item, onGrant = { onRequestPermission(item.id) })
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text("扩展 / 非必要权限 (${optional.count { it.granted }}/${optional.size})", style = MaterialTheme.typography.labelMedium, color = WorkbenchColors.Cyan)
                Spacer(modifier = Modifier.height(6.dp))
                optional.forEach { item ->
                    PermissionRow(item = item, onGrant = { onRequestPermission(item.id) })
                }
            }
        }
    }

    // Provider Edit Dialog
    editingProvider?.let { initial ->
        var name by remember(initial.id) { mutableStateOf(initial.name) }
        var protocol by remember(initial.id) { mutableStateOf(initial.protocol) }
        var baseUrl by remember(initial.id) { mutableStateOf(initial.baseUrl) }
        var ggufPath by remember(initial.id) { mutableStateOf(initial.localModelPath) }

        AlertDialog(
            onDismissRequest = { editingProvider = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text(if (isNewProvider) "新增 Provider" else "编辑 Provider", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("API 协议格式", style = MaterialTheme.typography.labelMedium, color = WorkbenchColors.Cyan)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ApiProtocol.OPENAI to "OpenAI 兼容",
                            ApiProtocol.ANTHROPIC to "Anthropic (Claude)",
                            ApiProtocol.LOCAL_HTTP to "本地服务 (Ollama)",
                            ApiProtocol.LOCAL_GGUF_SLOT to "本地 .gguf 槽位"
                        ).chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pair.forEach { (proto, label) ->
                                    val sel = proto == protocol
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (sel) WorkbenchColors.EmeraldDim else WorkbenchColors.Background)
                                            .border(1.dp, if (sel) WorkbenchColors.Emerald else WorkbenchColors.Border, RoundedCornerShape(8.dp))
                                            .clickable {
                                        protocol = proto
                                        if (isNewProvider) {
                                            val defaultUrls = setOf(
                                                "https://api.openai.com/v1",
                                                "https://api.anthropic.com",
                                                "http://127.0.0.1:11434",
                                                ""
                                            )
                                            if (baseUrl.trim() in defaultUrls) {
                                                baseUrl = when (proto) {
                                                    ApiProtocol.OPENAI -> "https://api.openai.com/v1"
                                                    ApiProtocol.ANTHROPIC -> "https://api.anthropic.com"
                                                    ApiProtocol.LOCAL_HTTP -> "http://127.0.0.1:11434"
                                                    ApiProtocol.LOCAL_GGUF_SLOT -> ""
                                                }
                                            }
                                        }
                                    }
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (sel) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (protocol == ApiProtocol.LOCAL_GGUF_SLOT) {
                        OutlinedTextField(
                            value = ggufPath,
                            onValueChange = { ggufPath = it },
                            label = { Text("本地 .gguf 模型路径") },
                            textStyle = TerminalTextStyle,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        val cleanedUrl = OpenAiAdapter.normalizeBaseUrl(baseUrl)
                        val validUrl = OpenAiAdapter.isValidHttpUrl(cleanedUrl)
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("厂商链接 (Base URL，如 https://api.xxx.com/v1)") },
                            textStyle = TerminalTextStyle,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (baseUrl.isNotBlank()) {
                            val resolvedPreview = when (protocol) {
                                ApiProtocol.ANTHROPIC -> AnthropicAdapter.messagesUrl(cleanedUrl)
                                else -> OpenAiAdapter.chatCompletionsUrl(cleanedUrl)
                            }
                            Text(
                                text = if (validUrl) "实际接口: $resolvedPreview" else "链接格式无效，请填写以 https:// 或 http:// 开头的 API 地址",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (validUrl) WorkbenchColors.Emerald else WorkbenchColors.Red
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val sanitizedUrl = if (protocol == ApiProtocol.LOCAL_GGUF_SLOT) "" else OpenAiAdapter.normalizeBaseUrl(baseUrl)
                    val resolvedModels = if (isNewProvider && protocol != ApiProtocol.OPENAI && initial.models == listOf("gpt-4o-mini")) {
                        when (protocol) {
                            ApiProtocol.ANTHROPIC -> listOf("claude-3-7-sonnet-20250219")
                            ApiProtocol.LOCAL_HTTP -> listOf("qwen2.5-coder:7b")
                            ApiProtocol.LOCAL_GGUF_SLOT -> listOf("dedicated-gguf")
                            ApiProtocol.OPENAI -> initial.models
                        }
                    } else {
                        initial.models
                    }
                    val resolvedSelected = if (isNewProvider && protocol != ApiProtocol.OPENAI && initial.selectedModel == "gpt-4o-mini") {
                        resolvedModels.firstOrNull().orEmpty()
                    } else {
                        initial.selectedModel
                    }
                    val updated = initial.copy(
                        name = name.trim().ifBlank { initial.name },
                        protocol = protocol,
                        baseUrl = sanitizedUrl,
                        models = resolvedModels,
                        selectedModel = resolvedSelected,
                        localModelPath = ggufPath.trim()
                    )
                    viewModel.repo.upsertProvider(updated)
                    viewModel.repo.selectProvider(updated.id)
                    editingProvider = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingProvider = null }) { Text("取消") }
            }
        )
    }

    // Key Add/Edit Dialog
    editingKeyPair?.let { (providerId, existingKey) ->
        var label by remember(existingKey?.id) { mutableStateOf(existingKey?.label ?: "主 Key") }
        var secret by remember(existingKey?.id) { mutableStateOf(existingKey?.secret.orEmpty()) }

        AlertDialog(
            onDismissRequest = { editingKeyPair = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text(if (existingKey == null) "添加 API Key" else "编辑 API Key", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Key 备注名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("API Key Secret") },
                        textStyle = TerminalTextStyle,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (secret.isNotBlank()) {
                        viewModel.addOrUpdateKey(providerId, existingKey, label, secret)
                    }
                    editingKeyPair = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingKeyPair = null }) { Text("取消") }
            }
        )
    }

    // Add Model Dialog
    showAddModelDialog?.let { p ->
        var modelName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddModelDialog = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text("手动添加模型", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("模型 ID (如 deepseek-chat)") },
                    textStyle = TerminalTextStyle,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (modelName.isNotBlank()) {
                        viewModel.repo.selectModel(p.id, modelName.trim())
                    }
                    showAddModelDialog = null
                }) { Text("添加并选中") }
            },
            dismissButton = {
                TextButton(onClick = { showAddModelDialog = null }) { Text("取消") }
            }
        )
    }

    // Backup Export Dialog
    showBackupDialog?.let { json ->
        AlertDialog(
            onDismissRequest = { showBackupDialog = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text("配置备份 JSON", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = json,
                    onValueChange = {},
                    readOnly = true,
                    textStyle = TerminalTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("rt_shell_backup", json))
                    viewModel.showToast("已复制备份 JSON")
                    showBackupDialog = null
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = null }) { Text("关闭") }
            }
        )
    }

    // Backup Import Dialog
    if (showImportDialog) {
        var jsonInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = WorkbenchColors.Surface,
            title = { Text("导入配置 JSON", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = jsonInput,
                    onValueChange = { jsonInput = it },
                    label = { Text("粘贴备份 JSON") },
                    textStyle = TerminalTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.repo.importBackupJson(jsonInput)
                        .onSuccess { count -> viewModel.showToast("成功导入 $count 个 Provider") }
                        .onFailure { err -> viewModel.showToast("导入失败: ${err.message}") }
                    showImportDialog = false
                }) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PermissionRow(
    item: PermissionItemStatus,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(WorkbenchColors.Background)
            .border(1.dp, WorkbenchColors.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(item.desc, style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (item.granted) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(WorkbenchColors.EmeraldDim.copy(alpha = 0.6f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text("已授予", style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.Emerald)
            }
        } else {
            OutlinedButton(
                onClick = onGrant,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(28.dp)
            ) {
                Text("授予", style = MaterialTheme.typography.labelSmall, color = WorkbenchColors.Amber)
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = WorkbenchColors.Surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(10.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = WorkbenchColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

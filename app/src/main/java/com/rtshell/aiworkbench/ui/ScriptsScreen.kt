package com.rtshell.aiworkbench.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rtshell.aiworkbench.terminal.ShellScriptItem
import com.rtshell.aiworkbench.terminal.WorkspaceFileItem
import com.rtshell.aiworkbench.ui.theme.TerminalTextStyle
import com.rtshell.aiworkbench.ui.theme.WorkbenchColors
import java.io.File

@Composable
fun ScriptsScreen(viewModel: WorkbenchViewModel) {
    var subTab by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WorkbenchColors.Background)
    ) {
        TabRow(
            selectedTabIndex = subTab,
            containerColor = WorkbenchColors.Surface,
            contentColor = WorkbenchColors.Emerald
        ) {
            Tab(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                text = { Text("SH 脚本", style = MaterialTheme.typography.titleSmall) }
            )
            Tab(
                selected = subTab == 1,
                onClick = {
                    viewModel.refreshCurrentDir()
                    subTab = 1
                },
                text = { Text("文件管理", style = MaterialTheme.typography.titleSmall) }
            )
        }

        if (subTab == 0) {
            ScriptsTabContent(viewModel)
        } else {
            FileManagerTabContent(viewModel)
        }
    }
}

@Composable
internal fun ScriptsTabContent(viewModel: WorkbenchViewModel) {
    val scripts by viewModel.scriptManager.scripts.collectAsState()
    val taskSettings by viewModel.taskSettings.collectAsState()

    var runningScript by remember { mutableStateOf<ShellScriptItem?>(null) }
    var editingScriptName by remember { mutableStateOf<String?>(null) }
    var editingScriptContent by remember { mutableStateOf("") }
    var showNewScriptDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "共 ${scripts.size} 个脚本 (自动 chmod 777)",
                style = MaterialTheme.typography.bodySmall,
                color = WorkbenchColors.TextSecondary
            )
            Button(
                onClick = {
                    editingScriptName = "custom_${System.currentTimeMillis() % 10000}.sh"
                    editingScriptContent = """
                        #!/system/bin/sh
                        # @title 自定义工具脚本
                        # @desc 在此处填写脚本说明
                        # @param TARGET|目标参数|default
                        
                        echo "Running with TARGET=${'$'}TARGET"
                    """.trimIndent()
                    showNewScriptDialog = true
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = WorkbenchColors.Emerald,
                    contentColor = WorkbenchColors.Background
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("新建脚本", style = MaterialTheme.typography.labelMedium)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(scripts, key = { it.filePath }) { script ->
                Surface(
                    color = WorkbenchColors.Surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, WorkbenchColors.Border, RoundedCornerShape(10.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = WorkbenchColors.Emerald,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = script.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = script.fileName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WorkbenchColors.Cyan
                                    )
                                }
                            }
                            if (script.isBuiltIn) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(WorkbenchColors.EmeraldDim.copy(alpha = 0.5f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "内置",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WorkbenchColors.Emerald
                                    )
                                }
                            }
                        }

                        if (script.description.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = script.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = WorkbenchColors.TextSecondary
                            )
                        }

                        if (script.params.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "参数: ${script.params.joinToString(", ") { it.name }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = WorkbenchColors.TextMuted
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        val aiAllowed = script.fileName in taskSettings.aiAllowedScripts
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(WorkbenchColors.Background)
                                .border(1.dp, if (aiAllowed) WorkbenchColors.Emerald else WorkbenchColors.Border, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (aiAllowed) "允许 AI 调用：已开启" else "允许 AI 调用：已关闭",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (aiAllowed) WorkbenchColors.Emerald else WorkbenchColors.TextSecondary
                            )
                            Switch(
                                checked = aiAllowed,
                                onCheckedChange = { viewModel.setScriptAiAllowed(script.fileName, it) }
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { runningScript = script },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = WorkbenchColors.Emerald,
                                    contentColor = WorkbenchColors.Background
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("运行", style = MaterialTheme.typography.labelMedium)
                            }

                            IconButton(
                                onClick = {
                                    editingScriptName = script.fileName
                                    editingScriptContent = viewModel.scriptManager.readScriptContent(script.fileName)
                                    showNewScriptDialog = false
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "编辑", tint = WorkbenchColors.Cyan, modifier = Modifier.size(18.dp))
                            }

                            IconButton(
                                onClick = {
                                    val ok = viewModel.chmod777Target(File(script.filePath))
                                    viewModel.showToast(if (ok) "chmod 777 成功: ${script.fileName}" else "chmod 777 失败")
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.LockOpen, contentDescription = "777", tint = WorkbenchColors.Amber, modifier = Modifier.size(18.dp))
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            IconButton(
                                onClick = { viewModel.deleteScript(script.fileName) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", tint = WorkbenchColors.Red, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // @param Run Dialog
    runningScript?.let { script ->
        val paramValues = remember(script.filePath) {
            mutableStateMapOf<String, String>().apply {
                script.params.forEach { put(it.name, it.defaultValue) }
            }
        }
        var runInBg by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { runningScript = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text("运行: ${script.title}", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (script.params.isEmpty()) {
                        Text("该脚本无需参数，可直接执行。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        script.params.forEach { param ->
                            OutlinedTextField(
                                value = paramValues[param.name].orEmpty(),
                                onValueChange = { paramValues[param.name] = it },
                                label = { Text("${param.label} (${param.name})") },
                                textStyle = TerminalTextStyle,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("后台服务运行", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "通过 Foreground Service 在后台持续执行",
                                style = MaterialTheme.typography.bodySmall,
                                color = WorkbenchColors.TextSecondary
                            )
                        }
                        Switch(checked = runInBg, onCheckedChange = { runInBg = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.runScript(script, paramValues.toMap(), runInBg)
                        runningScript = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WorkbenchColors.Emerald,
                        contentColor = WorkbenchColors.Background
                    )
                ) {
                    Text("立即执行")
                }
            },
            dismissButton = {
                TextButton(onClick = { runningScript = null }) {
                    Text("取消")
                }
            }
        )
    }

    // Script Editor Dialog
    editingScriptName?.let { initialName ->
        var fileNameInput by remember(initialName) { mutableStateOf(initialName) }
        var contentInput by remember(initialName) { mutableStateOf(editingScriptContent) }

        AlertDialog(
            onDismissRequest = { editingScriptName = null },
            containerColor = WorkbenchColors.Surface,
            title = {
                Text(
                    if (showNewScriptDialog) "新建 Shell 脚本" else "编辑脚本",
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fileNameInput,
                        onValueChange = { fileNameInput = it },
                        label = { Text("文件名 (.sh)") },
                        singleLine = true,
                        textStyle = TerminalTextStyle,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = contentInput,
                        onValueChange = { contentInput = it },
                        label = { Text("脚本内容 (LF)") },
                        textStyle = TerminalTextStyle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveScript(fileNameInput, contentInput)
                        editingScriptName = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WorkbenchColors.Emerald,
                        contentColor = WorkbenchColors.Background
                    )
                ) {
                    Text("保存并 777")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingScriptName = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
internal fun FileManagerTabContent(viewModel: WorkbenchViewModel) {
    val currentDir by viewModel.currentDir.collectAsState()
    val items by viewModel.dirItems.collectAsState()

    var editingFile by remember { mutableStateOf<File?>(null) }
    var editingFileText by remember { mutableStateOf("") }
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }

    val relativePath = remember(currentDir) {
        val root = viewModel.workDir.absolutePath
        val cur = currentDir.absolutePath
        if (cur == root) "/workspace" else "/workspace" + cur.removePrefix(root)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Breadcrumb + Create actions
        Surface(color = WorkbenchColors.SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { viewModel.navigateUp() },
                    enabled = currentDir.absolutePath != viewModel.workDir.absolutePath,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = "上级目录",
                        tint = if (currentDir.absolutePath != viewModel.workDir.absolutePath) {
                            WorkbenchColors.Cyan
                        } else {
                            WorkbenchColors.TextMuted
                        }
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = relativePath,
                    style = MaterialTheme.typography.labelMedium,
                    color = WorkbenchColors.Cyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showCreateFileDialog = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "新建文件", tint = WorkbenchColors.Emerald)
                }
                IconButton(onClick = { showCreateFolderDialog = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "新建目录", tint = WorkbenchColors.Amber)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(items, key = { it.path }) { item ->
                FileRowItem(
                    item = item,
                    onClick = {
                        val file = File(item.path)
                        if (item.isDirectory) {
                            viewModel.navigateToDir(file)
                        } else {
                            editingFile = file
                            editingFileText = viewModel.fileManager.readText(file)
                        }
                    },
                    onChmod777 = {
                        val ok = viewModel.chmod777Target(File(item.path))
                        viewModel.showToast(if (ok) "chmod 777 成功: ${item.name}" else "chmod 777 失败")
                    },
                    onDelete = {
                        viewModel.deleteWorkspaceItem(File(item.path))
                    }
                )
            }
        }
    }

    // File Editor Dialog
    editingFile?.let { target ->
        AlertDialog(
            onDismissRequest = { editingFile = null },
            containerColor = WorkbenchColors.Surface,
            title = { Text(target.name, style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = editingFileText,
                    onValueChange = { editingFileText = it },
                    textStyle = TerminalTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveWorkspaceFile(target, editingFileText)
                        editingFile = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WorkbenchColors.Emerald,
                        contentColor = WorkbenchColors.Background
                    )
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingFile = null }) {
                    Text("关闭")
                }
            }
        )
    }

    if (showCreateFileDialog) {
        var name by remember { mutableStateOf("note.txt") }
        AlertDialog(
            onDismissRequest = { showCreateFileDialog = false },
            containerColor = WorkbenchColors.Surface,
            title = { Text("新建文件", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("文件名") },
                    singleLine = true,
                    textStyle = TerminalTextStyle,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) viewModel.createFileInCurrentDir(name.trim())
                    showCreateFileDialog = false
                }) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFileDialog = false }) { Text("取消") }
            }
        )
    }

    if (showCreateFolderDialog) {
        var name by remember { mutableStateOf("new_dir") }
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            containerColor = WorkbenchColors.Surface,
            title = { Text("新建目录", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("目录名") },
                    singleLine = true,
                    textStyle = TerminalTextStyle,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) viewModel.createFolderInCurrentDir(name.trim())
                    showCreateFolderDialog = false
                }) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun FileRowItem(
    item: WorkspaceFileItem,
    onClick: () -> Unit,
    onChmod777: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = WorkbenchColors.Surface,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, WorkbenchColors.BorderSubtle, RoundedCornerShape(8.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                contentDescription = null,
                tint = if (item.isDirectory) WorkbenchColors.Amber else WorkbenchColors.Cyan,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.permissions}  ${if (item.isDirectory) "目录" else "${item.sizeBytes} B"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = WorkbenchColors.TextMuted
                )
            }
            IconButton(onClick = onChmod777, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.LockOpen, contentDescription = "777", tint = WorkbenchColors.Emerald, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "删除", tint = WorkbenchColors.Red, modifier = Modifier.size(16.dp))
            }
        }
    }
}

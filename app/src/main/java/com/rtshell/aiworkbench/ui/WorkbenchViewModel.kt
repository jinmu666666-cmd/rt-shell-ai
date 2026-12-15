package com.rtshell.aiworkbench.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rtshell.aiworkbench.ai.AiRequest
import com.rtshell.aiworkbench.ai.AiStreamEvent
import com.rtshell.aiworkbench.ai.ConnectionTestResult
import com.rtshell.aiworkbench.ai.LocalProxyServer
import com.rtshell.aiworkbench.ai.UnifiedAiRouter
import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.AndroidKeystoreCipher
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ChatMessage
import com.rtshell.aiworkbench.data.ConfigRepository
import com.rtshell.aiworkbench.data.PromptTemplate
import com.rtshell.aiworkbench.data.ProxySettings
import com.rtshell.aiworkbench.terminal.AiScriptAgent
import com.rtshell.aiworkbench.terminal.ScriptAgentState
import com.rtshell.aiworkbench.terminal.ScreenControlEngine
import com.rtshell.aiworkbench.terminal.ScreenControlMode
import com.rtshell.aiworkbench.terminal.ScreenControlRuntime
import com.rtshell.aiworkbench.terminal.ScreenControlState
import com.rtshell.aiworkbench.terminal.ScriptManager
import com.rtshell.aiworkbench.terminal.ScriptRunnerService
import com.rtshell.aiworkbench.terminal.ShellExecutor
import com.rtshell.aiworkbench.terminal.ShellMode
import com.rtshell.aiworkbench.terminal.ShellScriptItem
import com.rtshell.aiworkbench.terminal.WorkspaceFileItem
import com.rtshell.aiworkbench.terminal.WorkspaceFileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
    val isSystem: Boolean
)

class WorkbenchViewModel(application: Application) : AndroidViewModel(application) {

    val workDir: File = File(application.filesDir, "workspace").apply { mkdirs() }
    val scriptsDir: File = File(workDir, "scripts").apply { mkdirs() }
    private val configDir: File = File(application.filesDir, "config").apply { mkdirs() }

    val repo = ConfigRepository(configDir, AndroidKeystoreCipher())
    val aiRouter = UnifiedAiRouter(repo)
    val proxyServer = LocalProxyServer(repo, aiRouter)
    val shellExecutor = ShellExecutor(workDir)
    val scriptManager = ScriptManager(application, scriptsDir)
    val fileManager = WorkspaceFileManager(workDir)
    val screenControlEngine = ScreenControlEngine(
        workDir = workDir,
        router = aiRouter,
        onRecordTraining = { repo.appendTrainingRecord(it) }
    )
    val scriptAgent = AiScriptAgent(workDir, scriptManager, repo, aiRouter)

    val screenControlState: StateFlow<ScreenControlState> = ScreenControlRuntime.state
    val scriptAgentState: StateFlow<ScriptAgentState> = scriptAgent.state
    val taskSettings = repo.taskSettings
    val trainingRecords = repo.trainingRecords

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _aiTaskSubTab = MutableStateFlow(0)
    val aiTaskSubTab: StateFlow<Int> = _aiTaskSubTab.asStateFlow()

    private val _terminalSubTab = MutableStateFlow(0)
    val terminalSubTab: StateFlow<Int> = _terminalSubTab.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _selectedTemplateId = MutableStateFlow("tpl-general-assistant")
    val selectedTemplateId: StateFlow<String> = _selectedTemplateId.asStateFlow()

    private val _jsonMode = MutableStateFlow(false)
    val jsonMode: StateFlow<Boolean> = _jsonMode.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val _testingProviderId = MutableStateFlow<String?>(null)
    val testingProviderId: StateFlow<String?> = _testingProviderId.asStateFlow()

    private val _fetchingModelsProviderId = MutableStateFlow<String?>(null)
    val fetchingModelsProviderId: StateFlow<String?> = _fetchingModelsProviderId.asStateFlow()

    private val _connectionResults = MutableStateFlow<Map<String, ConnectionTestResult>>(emptyMap())
    val connectionResults: StateFlow<Map<String, ConnectionTestResult>> = _connectionResults.asStateFlow()

    private val _currentDir = MutableStateFlow(workDir)
    val currentDir: StateFlow<File> = _currentDir.asStateFlow()

    private val _dirItems = MutableStateFlow<List<WorkspaceFileItem>>(emptyList())
    val dirItems: StateFlow<List<WorkspaceFileItem>> = _dirItems.asStateFlow()

    private val _permissionItems = MutableStateFlow<List<PermissionItemStatus>>(emptyList())
    val permissionItems: StateFlow<List<PermissionItemStatus>> = _permissionItems.asStateFlow()

    private var chatJob: Job? = null

    init {
        scriptManager.syncBuiltInScriptsAndChmod777()
        refreshCurrentDir()
        refreshPermissions()

        val proxyCfg = repo.proxySettings.value
        if (proxyCfg.enabled) {
            proxyServer.start(proxyCfg.port)
        }

        FloatingConsoleService.shellExecutor = shellExecutor
        FloatingConsoleService.scriptManager = scriptManager
        FloatingConsoleService.envProvider = { buildSafeShellEnv() }
        FloatingConsoleService.onSendLogToAi = { sendTerminalLogToAi() }
        FloatingConsoleService.onOpenMainApp = { /* MainActivity comes to front */ }

        requestRootPermission(silentIfDenied = true)
    }

    fun selectTab(index: Int) {
        _selectedTab.value = index
    }

    fun selectAiTaskSubTab(index: Int) {
        _aiTaskSubTab.value = index
    }

    fun selectTerminalSubTab(index: Int) {
        _terminalSubTab.value = index
    }

    fun updateDefaultGoal(goal: String) {
        repo.updateDefaultGoal(goal)
        showToast("默认目标已保存: ${repo.taskSettings.value.defaultGoal}")
    }

    fun setScriptAiAllowed(fileName: String, allowed: Boolean) {
        repo.setScriptAiAllowed(fileName, allowed)
    }

    fun setRecordTrainingData(enabled: Boolean) {
        repo.setRecordTrainingData(enabled)
    }

    fun startScriptAgent(goal: String) {
        scriptAgent.start(goal = goal, envOverrides = buildSafeShellEnv())
    }

    fun stopScriptAgent() {
        scriptAgent.stop()
    }

    fun exportTrainingJsonlToFile(): File {
        val outFile = File(workDir, "training_dataset.jsonl")
        outFile.writeText(repo.exportTrainingJsonl(), Charsets.UTF_8)
        refreshCurrentDir()
        return outFile
    }

    fun clearTrainingRecords() {
        repo.clearTrainingRecords()
        showToast("已清空训练样本")
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun refreshPermissions() {
        _permissionItems.value = PermissionManager.checkAll(
            context = getApplication(),
            rootGranted = shellExecutor.rootAvailable.value
        )
    }

    // --- Shell & Root ---

    fun setShellMode(mode: ShellMode) {
        shellExecutor.setShellMode(mode)
    }

    fun requestRootPermission(silentIfDenied: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val granted = shellExecutor.probeRoot()
            if (granted) {
                runCatching {
                    val cmd = "chmod -R 777 \"${workDir.absolutePath}\""
                    ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start().waitFor()
                }
                scriptManager.refresh()
                refreshCurrentDir()
                if (!silentIfDenied) {
                    showToast("Root 权限已授权，工作区已设置 777")
                }
            } else if (!silentIfDenied) {
                showToast("未获取到 Root 权限，请检查 Magisk/KernelSU/APatch 授权")
            }
            refreshPermissions()
        }
    }

    fun buildSafeShellEnv(): Map<String, String> {
        val activeProvider = repo.getActiveProvider()
        val proxyCfg = repo.proxySettings.value
        val port = proxyCfg.port
        return mapOf(
            "WORK_DIR" to workDir.absolutePath,
            "SCRIPTS_DIR" to scriptsDir.absolutePath,
            "AI_PROXY_PORT" to port.toString(),
            "AI_PROXY_URL" to "http://127.0.0.1:$port",
            "AI_ACTIVE_PROVIDER" to (activeProvider?.name.orEmpty()),
            "AI_ACTIVE_MODEL" to (activeProvider?.selectedModel.orEmpty())
        )
    }

    fun runShellCommand(command: String) {
        shellExecutor.runCommand(command, buildSafeShellEnv())
    }

    fun sendShellInput(input: String) {
        shellExecutor.sendInput(input)
    }

    fun stopShell() {
        shellExecutor.stopCurrent()
    }

    fun clearTerminal() {
        shellExecutor.clear()
    }

    fun runScript(
        script: ShellScriptItem,
        params: Map<String, String>,
        runInBackground: Boolean
    ) {
        val file = File(script.filePath)
        val env = buildSafeShellEnv()
        if (runInBackground) {
            ScriptRunnerService.startScript(
                context = getApplication(),
                scriptFile = file,
                title = script.title,
                workDir = workDir,
                paramValues = params,
                envOverrides = env,
                shellMode = shellExecutor.shellMode.value
            )
            showToast("已启动后台服务运行: ${script.title}")
        } else {
            chmod777Target(file)
            shellExecutor.runScript(file, params, env)
            _selectedTab.value = 1
            _terminalSubTab.value = 1
        }
    }

    fun saveScript(fileName: String, content: String) {
        val saved = scriptManager.saveScript(fileName, content)
        chmod777Target(saved)
        showToast("已保存脚本: ${saved.name} (chmod 777)")
    }

    fun deleteScript(fileName: String) {
        if (scriptManager.deleteScript(fileName)) {
            showToast("已删除脚本: $fileName")
        }
    }

    fun chmod777Target(target: File): Boolean {
        if (shellExecutor.shellMode.value == ShellMode.ROOT_SU && shellExecutor.rootAvailable.value == true) {
            val rootOk = runCatching {
                val escaped = target.absolutePath.replace("\"", "\\\"")
                val proc = ProcessBuilder("su", "-c", "chmod 777 \"$escaped\"")
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor() == 0
            }.getOrDefault(false)
            if (rootOk) {
                refreshCurrentDir()
                return true
            }
        }
        val ok = fileManager.chmod777(target)
        refreshCurrentDir()
        return ok
    }

    // --- Screen Control ---

    fun startScreenControl(
        goal: String,
        mode: ScreenControlMode,
        maxSteps: Int,
        stepIntervalMs: Long,
        useVision: Boolean,
        useUiTree: Boolean,
        targetPackage: String = "",
        targetAppName: String = "不限定（当前前台）",
        autoLaunchTarget: Boolean = true,
        restrictToTargetApp: Boolean = true
    ) {
        if (goal.isBlank()) {
            showToast("请先输入操控目标")
            return
        }
        val app = getApplication<Application>()
        screenControlEngine.start(
            goal = goal,
            mode = mode,
            maxSteps = maxSteps,
            stepIntervalMs = stepIntervalMs,
            useVision = useVision,
            useUiTree = useUiTree,
            targetPackage = targetPackage,
            targetAppName = targetAppName,
            autoLaunchTarget = autoLaunchTarget,
            restrictToTargetApp = restrictToTargetApp
        )
        if (FloatingConsoleService.hasOverlayPermission(app)) {
            FloatingConsoleService.startControlPill(app)
        }
    }

    fun exportScreenControlReport(): String {
        return screenControlEngine.exportReportMarkdown()
    }

    suspend fun loadInstalledApps(includeSystem: Boolean): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = getApplication<Application>().packageManager
        val apps = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
        apps.mapNotNull { info ->
            val isSys = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystem && isSys) return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
            InstalledAppInfo(label = label, packageName = info.packageName, isSystem = isSys)
        }.sortedBy { it.label.lowercase() }
    }

    fun togglePauseScreenControl() {
        screenControlEngine.togglePause()
    }

    fun confirmNextScreenStep() {
        screenControlEngine.confirmNextStep()
    }

    fun stopScreenControl() {
        screenControlEngine.stop()
        FloatingConsoleService.stopControlPill(getApplication())
    }

    // --- File Manager ---

    fun refreshCurrentDir() {
        _dirItems.value = fileManager.listDir(_currentDir.value)
    }

    fun navigateToDir(dir: File) {
        if (dir.exists() && dir.isDirectory) {
            _currentDir.value = dir
            refreshCurrentDir()
        }
    }

    fun navigateUp() {
        val current = _currentDir.value
        val parent = current.parentFile ?: return
        if (current.absolutePath != workDir.absolutePath) {
            _currentDir.value = parent
            refreshCurrentDir()
        }
    }

    fun createFileInCurrentDir(name: String, content: String = "") {
        val created = fileManager.createFile(_currentDir.value, name, content)
        chmod777Target(created)
        refreshCurrentDir()
        showToast("已创建文件: ${created.name}")
    }

    fun createFolderInCurrentDir(name: String) {
        val created = fileManager.createFolder(_currentDir.value, name)
        chmod777Target(created)
        refreshCurrentDir()
        showToast("已创建目录: ${created.name}")
    }

    fun saveWorkspaceFile(file: File, content: String) {
        fileManager.writeText(file, content)
        refreshCurrentDir()
        showToast("已保存: ${file.name}")
    }

    fun deleteWorkspaceItem(file: File) {
        if (fileManager.delete(file)) {
            refreshCurrentDir()
            showToast("已删除: ${file.name}")
        }
    }

    // --- AI Chat & Analysis ---

    fun selectTemplate(templateId: String) {
        _selectedTemplateId.value = templateId
    }

    fun setJsonMode(enabled: Boolean) {
        _jsonMode.value = enabled
    }

    fun sendTerminalLogToAi() {
        val rawLog = shellExecutor.exportOutputText()
        if (rawLog.isBlank()) {
            showToast("当前终端输出为空")
            return
        }
        val clipped = rawLog.lines().takeLast(120).joinToString("\n")
        _selectedTab.value = 0
        _aiTaskSubTab.value = 2
        _selectedTemplateId.value = "tpl-logcat-audit"
        sendChatMessage("请分析以下终端输出日志，指出关键错误或异常并给出可执行修复命令：\n\n```text\n$clipped\n```")
    }

    fun sendChatMessage(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() || _isStreaming.value) return

        val sessionId = repo.activeSessionId.value ?: repo.createSession().id
        val provider = repo.getActiveProvider()
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = trimmed,
            providerName = provider?.name.orEmpty(),
            modelName = provider?.selectedModel.orEmpty()
        )
        repo.appendMessage(sessionId, userMsg)

        val sessionMessages = repo.sessions.value
            .firstOrNull { it.id == sessionId }
            ?.messages
            ?.map { it.role to it.content }
            ?: listOf("user" to trimmed)

        val template = repo.promptTemplates.value.firstOrNull { it.id == _selectedTemplateId.value }
        val request = AiRequest(
            messages = sessionMessages,
            systemPrompt = template?.systemPrompt.orEmpty(),
            model = provider?.selectedModel.orEmpty(),
            stream = true,
            jsonMode = _jsonMode.value
        )

        _chatError.value = null
        _streamingText.value = ""
        _isStreaming.value = true

        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            val buffer = StringBuilder()
            aiRouter.streamChat(request, source = "UI").collect { event ->
                when (event) {
                    is AiStreamEvent.Delta -> {
                        buffer.append(event.text)
                        _streamingText.value = buffer.toString()
                    }
                    is AiStreamEvent.Completed -> {
                        val finalContent = event.fullText.ifBlank { buffer.toString() }
                        val assistantMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "assistant",
                            content = finalContent,
                            providerName = provider?.name.orEmpty(),
                            modelName = provider?.selectedModel.orEmpty(),
                            latencyMs = event.totalMs,
                            ttftMs = event.ttftMs,
                            promptTokens = event.promptTokens,
                            completionTokens = event.completionTokens
                        )
                        repo.appendMessage(sessionId, assistantMsg)
                        _streamingText.value = ""
                        _isStreaming.value = false
                    }
                    is AiStreamEvent.Error -> {
                        _chatError.value = "[HTTP ${event.statusCode}] ${event.message}"
                        _isStreaming.value = false
                    }
                }
            }
            _isStreaming.value = false
        }
    }

    fun stopChatStreaming() {
        chatJob?.cancel()
        chatJob = null
        val partial = _streamingText.value
        if (partial.isNotBlank()) {
            val sessionId = repo.activeSessionId.value
            val provider = repo.getActiveProvider()
            if (sessionId != null) {
                repo.appendMessage(
                    sessionId,
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        content = "$partial\n\n[已手动停止输出]",
                        providerName = provider?.name.orEmpty(),
                        modelName = provider?.selectedModel.orEmpty()
                    )
                )
            }
        }
        _streamingText.value = ""
        _isStreaming.value = false
    }

    fun exportActiveSessionMarkdown(): String {
        val activeId = repo.activeSessionId.value
        val session = repo.sessions.value.firstOrNull { it.id == activeId } ?: return ""
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("# ${session.title}")
            appendLine()
            appendLine("导出时间: ${fmt.format(Date())}")
            appendLine()
            session.messages.forEach { msg ->
                val roleTitle = if (msg.role == "user") "## User" else "## Assistant"
                appendLine(roleTitle)
                if (msg.role == "assistant" && msg.providerName.isNotBlank()) {
                    appendLine("> Provider: ${msg.providerName} | Model: ${msg.modelName} | TTFT: ${msg.ttftMs}ms | Latency: ${msg.latencyMs}ms | Tokens: ${msg.promptTokens}+${msg.completionTokens}")
                    appendLine()
                }
                appendLine(msg.content)
                appendLine()
            }
        }
    }

    // --- API Config, Proxy & Driver Probe ---

    fun testProviderConnection(provider: AiProviderConfig) {
        viewModelScope.launch {
            _testingProviderId.value = provider.id
            val result = withContext(Dispatchers.IO) {
                aiRouter.testConnection(provider)
            }
            _connectionResults.value = _connectionResults.value + (provider.id to result)
            _testingProviderId.value = null
            if (result.ok && result.fetchedModels.isNotEmpty()) {
                val merged = (provider.models + result.fetchedModels).distinct()
                repo.updateModels(provider.id, merged)
            }
            showToast(if (result.ok) "连接成功 (${result.latencyMs}ms)" else "连接失败: ${result.message}")
        }
    }

    fun fetchProviderModels(provider: AiProviderConfig) {
        viewModelScope.launch {
            _fetchingModelsProviderId.value = provider.id
            val res = withContext(Dispatchers.IO) {
                aiRouter.fetchModels(provider)
            }
            _fetchingModelsProviderId.value = null
            res.onSuccess { list ->
                if (list.isNotEmpty()) {
                    val merged = (list + provider.models).distinct()
                    val preferredSelected = if (provider.selectedModel.isBlank() || provider.selectedModel !in list) {
                        list.first()
                    } else {
                        provider.selectedModel
                    }
                    repo.updateModels(provider.id, merged, selectedModel = preferredSelected)
                    showToast("已拉取 ${list.size} 个模型")
                } else {
                    showToast("未返回模型列表")
                }
            }.onFailure { err ->
                showToast("拉取模型失败: ${err.message}")
            }
        }
    }

    fun updateProxySettings(settings: ProxySettings) {
        repo.updateProxySettings(settings)
        proxyServer.stop()
        if (settings.enabled) {
            proxyServer.start(settings.port)
                .onSuccess { showToast("本地代理已监听 127.0.0.1:${settings.port}") }
                .onFailure { showToast("代理启动失败: ${it.message}") }
        } else {
            showToast("本地代理已停止")
        }
    }

    fun upsertPromptTemplate(template: PromptTemplate) {
        repo.upsertPromptTemplate(template)
    }

    fun addOrUpdateKey(providerId: String, existing: ApiKeyEntry?, label: String, secret: String) {
        if (existing == null) {
            repo.addKey(providerId, label, secret)
        } else {
            repo.updateKey(providerId, existing.copy(label = label, secret = secret.trim()))
        }
    }

    override fun onCleared() {
        scriptAgent.stop()
        screenControlEngine.stop()
        proxyServer.stop()
        FloatingConsoleService.onSendLogToAi = null
        FloatingConsoleService.onOpenMainApp = null
        FloatingConsoleService.envProvider = null
        super.onCleared()
    }
}

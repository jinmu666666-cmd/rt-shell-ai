package com.rtshell.aiworkbench.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ConfigRepository(
    private val storageDir: File,
    private val cipher: KeyCipher
) {
    private val lock = Any()
    private val configFile = File(storageDir, "workbench_config.json")
    private val sessionsFile = File(storageDir, "workbench_sessions.json")
    private val logsFile = File(storageDir, "workbench_logs.json")
    private val trainingFile = File(storageDir, "training_records.json")

    private val _providers = MutableStateFlow<List<AiProviderConfig>>(emptyList())
    val providers: StateFlow<List<AiProviderConfig>> = _providers.asStateFlow()

    private val _activeProviderId = MutableStateFlow<String?>(null)
    val activeProviderId: StateFlow<String?> = _activeProviderId.asStateFlow()

    private val _sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val sessions: StateFlow<List<ChatSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _promptTemplates = MutableStateFlow<List<PromptTemplate>>(emptyList())
    val promptTemplates: StateFlow<List<PromptTemplate>> = _promptTemplates.asStateFlow()

    private val _proxySettings = MutableStateFlow(ProxySettings())
    val proxySettings: StateFlow<ProxySettings> = _proxySettings.asStateFlow()

    private val _requestLogs = MutableStateFlow<List<RequestLogEntry>>(emptyList())
    val requestLogs: StateFlow<List<RequestLogEntry>> = _requestLogs.asStateFlow()

    private val _taskSettings = MutableStateFlow(TaskSettings())
    val taskSettings: StateFlow<TaskSettings> = _taskSettings.asStateFlow()

    private val _trainingRecords = MutableStateFlow<List<TrainingRecord>>(emptyList())
    val trainingRecords: StateFlow<List<TrainingRecord>> = _trainingRecords.asStateFlow()

    init {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        loadAll()
    }

    fun getActiveProvider(): AiProviderConfig? {
        val currentId = _activeProviderId.value
        val list = _providers.value
        return list.firstOrNull { it.id == currentId } ?: list.firstOrNull()
    }

    fun selectProvider(id: String) = synchronized(lock) {
        if (_providers.value.any { it.id == id }) {
            _activeProviderId.value = id
            persistConfigLocked()
        }
    }

    fun upsertProvider(config: AiProviderConfig) = synchronized(lock) {
        val current = _providers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == config.id }
        if (idx >= 0) {
            current[idx] = config
        } else {
            current.add(config)
        }
        _providers.value = current
        if (_activeProviderId.value == null) {
            _activeProviderId.value = config.id
        }
        persistConfigLocked()
    }

    fun deleteProvider(id: String) = synchronized(lock) {
        val updated = _providers.value.filterNot { it.id == id }
        _providers.value = updated
        if (_activeProviderId.value == id) {
            _activeProviderId.value = updated.firstOrNull()?.id
        }
        persistConfigLocked()
    }

    fun addKey(providerId: String, label: String, secret: String) = synchronized(lock) {
        val newKey = ApiKeyEntry(
            id = UUID.randomUUID().toString(),
            label = label.ifBlank { "Key" },
            secret = secret.trim(),
            enabled = true
        )
        updateProviderLocked(providerId) { p ->
            val keys = p.keys + newKey
            val activeKey = p.activeKeyId ?: newKey.id
            p.copy(keys = keys, activeKeyId = activeKey)
        }
    }

    fun updateKey(providerId: String, key: ApiKeyEntry) = synchronized(lock) {
        updateProviderLocked(providerId) { p ->
            val updatedKeys = p.keys.map { if (it.id == key.id) key else it }
            p.copy(keys = updatedKeys)
        }
    }

    fun deleteKey(providerId: String, keyId: String) = synchronized(lock) {
        updateProviderLocked(providerId) { p ->
            val updatedKeys = p.keys.filterNot { it.id == keyId }
            val nextActive = if (p.activeKeyId == keyId) {
                updatedKeys.firstOrNull { it.enabled }?.id ?: updatedKeys.firstOrNull()?.id
            } else {
                p.activeKeyId
            }
            p.copy(keys = updatedKeys, activeKeyId = nextActive)
        }
    }

    fun setActiveKey(providerId: String, keyId: String) = synchronized(lock) {
        updateProviderLocked(providerId) { p ->
            if (p.keys.any { it.id == keyId }) {
                p.copy(activeKeyId = keyId)
            } else {
                p
            }
        }
    }

    fun updateModels(providerId: String, models: List<String>, selectedModel: String? = null) = synchronized(lock) {
        val cleaned = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        updateProviderLocked(providerId) { p ->
            val nextSelected = when {
                !selectedModel.isNullOrBlank() -> selectedModel.trim()
                p.selectedModel.isNotBlank() && (cleaned.isEmpty() || cleaned.contains(p.selectedModel)) -> p.selectedModel
                else -> cleaned.firstOrNull().orEmpty()
            }
            p.copy(models = cleaned, selectedModel = nextSelected)
        }
    }

    fun selectModel(providerId: String, model: String) = synchronized(lock) {
        val trimmed = model.trim()
        updateProviderLocked(providerId) { p ->
            val models = if (trimmed.isNotEmpty() && !p.models.contains(trimmed)) {
                p.models + trimmed
            } else {
                p.models
            }
            p.copy(models = models, selectedModel = trimmed)
        }
    }

    fun createSession(title: String = "新会话"): ChatSession = synchronized(lock) {
        val session = ChatSession(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { "新会话" },
            messages = emptyList(),
            updatedAt = System.currentTimeMillis()
        )
        _sessions.value = listOf(session) + _sessions.value
        _activeSessionId.value = session.id
        persistSessionsLocked()
        session
    }

    fun selectSession(id: String) = synchronized(lock) {
        if (_sessions.value.any { it.id == id }) {
            _activeSessionId.value = id
            persistSessionsLocked()
        }
    }

    fun deleteSession(id: String) = synchronized(lock) {
        val remaining = _sessions.value.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val fresh = ChatSession(
                id = UUID.randomUUID().toString(),
                title = "新会话",
                messages = emptyList(),
                updatedAt = System.currentTimeMillis()
            )
            _sessions.value = listOf(fresh)
            _activeSessionId.value = fresh.id
        } else {
            _sessions.value = remaining
            if (_activeSessionId.value == id) {
                _activeSessionId.value = remaining.first().id
            }
        }
        persistSessionsLocked()
    }

    fun appendMessage(sessionId: String, msg: ChatMessage) = synchronized(lock) {
        val current = _sessions.value.toMutableList()
        val idx = current.indexOfFirst { it.id == sessionId }
        if (idx >= 0) {
            val old = current[idx]
            val autoTitle = if (old.messages.isEmpty() && msg.role == "user" && old.title == "新会话") {
                msg.content.trim().lineSequence().firstOrNull()?.take(20)?.ifBlank { old.title } ?: old.title
            } else {
                old.title
            }
            current[idx] = old.copy(
                title = autoTitle,
                messages = old.messages + msg,
                updatedAt = System.currentTimeMillis()
            )
            _sessions.value = current
            persistSessionsLocked()
        }
    }

    fun clearSessionMessages(sessionId: String) = synchronized(lock) {
        val current = _sessions.value.map { s ->
            if (s.id == sessionId) s.copy(messages = emptyList(), updatedAt = System.currentTimeMillis()) else s
        }
        _sessions.value = current
        persistSessionsLocked()
    }

    fun upsertPromptTemplate(t: PromptTemplate) = synchronized(lock) {
        val current = _promptTemplates.value.toMutableList()
        val idx = current.indexOfFirst { it.id == t.id }
        if (idx >= 0) {
            current[idx] = t
        } else {
            current.add(t)
        }
        _promptTemplates.value = current
        persistConfigLocked()
    }

    fun deletePromptTemplate(id: String) = synchronized(lock) {
        _promptTemplates.value = _promptTemplates.value.filterNot { it.id == id }
        persistConfigLocked()
    }

    fun updateProxySettings(s: ProxySettings) = synchronized(lock) {
        _proxySettings.value = s
        persistConfigLocked()
    }

    fun recordRequestLog(entry: RequestLogEntry) = synchronized(lock) {
        val updated = (listOf(entry) + _requestLogs.value).take(500)
        _requestLogs.value = updated
        persistLogsLocked()
    }

    fun clearRequestLogs() = synchronized(lock) {
        _requestLogs.value = emptyList()
        persistLogsLocked()
    }

    fun updateDefaultGoal(goal: String) = synchronized(lock) {
        val cleaned = goal.trim().ifBlank { "赢下比赛" }
        _taskSettings.value = _taskSettings.value.copy(defaultGoal = cleaned)
        persistConfigLocked()
    }

    fun setScriptAiAllowed(fileName: String, allowed: Boolean) = synchronized(lock) {
        val safeName = File(fileName).name
        val current = _taskSettings.value.aiAllowedScripts.toMutableSet()
        if (allowed) current.add(safeName) else current.remove(safeName)
        _taskSettings.value = _taskSettings.value.copy(aiAllowedScripts = current)
        persistConfigLocked()
    }

    fun isScriptAiAllowed(fileName: String): Boolean {
        val safeName = File(fileName).name
        return safeName in _taskSettings.value.aiAllowedScripts
    }

    fun setRecordTrainingData(enabled: Boolean) = synchronized(lock) {
        _taskSettings.value = _taskSettings.value.copy(recordTrainingData = enabled)
        persistConfigLocked()
    }

    fun appendTrainingRecord(record: TrainingRecord) = synchronized(lock) {
        if (!_taskSettings.value.recordTrainingData) return@synchronized
        val updated = (_trainingRecords.value + record).takeLast(500)
        _trainingRecords.value = updated
        persistTrainingLocked()
    }

    fun exportTrainingJsonl(): String = synchronized(lock) {
        _trainingRecords.value.joinToString("\n") { rec ->
            val messages = JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", "你是AI游戏脚本执行助手，当前任务类型：${rec.taskType}，目标：${rec.goal}")
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", rec.inputContext)
                })
                put(JSONObject().apply {
                    put("role", "assistant")
                    put("content", rec.aiOutput)
                })
            }
            val meta = JSONObject().apply {
                put("task_type", rec.taskType)
                put("goal", rec.goal)
                put("action", rec.actionTaken)
                put("tool_output", rec.toolOutput)
                put("timestamp", rec.timestamp)
            }
            JSONObject().apply {
                put("messages", messages)
                put("meta", meta)
            }.toString()
        }
    }

    fun clearTrainingRecords() = synchronized(lock) {
        _trainingRecords.value = emptyList()
        persistTrainingLocked()
    }

    fun exportBackupJson(includeSecrets: Boolean): String = synchronized(lock) {
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("includeSecrets", includeSecrets)
        root.put("activeProviderId", _activeProviderId.value ?: "")
        root.put("providers", providersToJson(_providers.value, encryptSecrets = false, maskSecrets = !includeSecrets))
        root.put("promptTemplates", templatesToJson(_promptTemplates.value))
        root.put("proxySettings", proxyToJson(_proxySettings.value, includeToken = includeSecrets))
        root.toString(2)
    }

    fun importBackupJson(json: String): Result<Int> = synchronized(lock) {
        runCatching {
            val root = JSONObject(json)
            val importedProviders = jsonToProviders(root.optJSONArray("providers") ?: JSONArray(), encrypted = false)
            if (importedProviders.isEmpty()) {
                error("备份中未包含有效 Provider 配置")
            }

            // Merge or replace by id; if existing has real secret and imported is masked, preserve existing secret
            val existingById = _providers.value.associateBy { it.id }
            val mergedProviders = importedProviders.map { imp ->
                val old = existingById[imp.id]
                val resolvedKeys = imp.keys.map { k ->
                    val isMasked = k.secret.contains("****") || k.secret == "(未配置)"
                    if (isMasked && old != null) {
                        val oldKey = old.keys.firstOrNull { it.id == k.id || it.label == k.label }
                        if (oldKey != null) k.copy(secret = oldKey.secret) else k.copy(secret = "")
                    } else {
                        k
                    }
                }
                imp.copy(keys = resolvedKeys)
            }

            // Keep any built-in presets missing from backup
            val mergedIds = mergedProviders.map { it.id }.toSet()
            val extraExisting = _providers.value.filterNot { it.id in mergedIds }
            _providers.value = mergedProviders + extraExisting

            val importedActive = root.optString("activeProviderId", "")
            if (importedActive.isNotBlank() && _providers.value.any { it.id == importedActive }) {
                _activeProviderId.value = importedActive
            } else if (_activeProviderId.value == null) {
                _activeProviderId.value = _providers.value.firstOrNull()?.id
            }

            root.optJSONArray("promptTemplates")?.let { arr ->
                val importedTemplates = jsonToTemplates(arr)
                if (importedTemplates.isNotEmpty()) {
                    _promptTemplates.value = importedTemplates
                }
            }

            root.optJSONObject("proxySettings")?.let { obj ->
                _proxySettings.value = jsonToProxy(obj)
            }

            persistConfigLocked()
            importedProviders.size
        }
    }

    private fun updateProviderLocked(providerId: String, transform: (AiProviderConfig) -> AiProviderConfig) {
        val current = _providers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == providerId }
        if (idx >= 0) {
            current[idx] = transform(current[idx])
            _providers.value = current
            persistConfigLocked()
        }
    }

    private fun loadAll() = synchronized(lock) {
        if (configFile.exists()) {
            runCatching {
                val root = JSONObject(configFile.readText())
                val loadedProviders = jsonToProviders(root.optJSONArray("providers") ?: JSONArray(), encrypted = true)
                _providers.value = if (loadedProviders.isNotEmpty()) loadedProviders else BuiltInPresets.defaultProviders()
                val activeId = root.optString("activeProviderId", "")
                _activeProviderId.value = if (activeId.isNotBlank() && _providers.value.any { it.id == activeId }) {
                    activeId
                } else {
                    _providers.value.firstOrNull()?.id
                }
                val loadedTemplates = jsonToTemplates(root.optJSONArray("promptTemplates") ?: JSONArray())
                _promptTemplates.value = if (loadedTemplates.isNotEmpty()) loadedTemplates else BuiltInPresets.defaultPromptTemplates()
                root.optJSONObject("proxySettings")?.let { _proxySettings.value = jsonToProxy(it) }
                root.optJSONObject("taskSettings")?.let { _taskSettings.value = jsonToTaskSettings(it) }
            }.onFailure {
                initDefaultConfigLocked()
            }
        } else {
            initDefaultConfigLocked()
        }

        if (sessionsFile.exists()) {
            runCatching {
                val root = JSONObject(sessionsFile.readText())
                val loadedSessions = jsonToSessions(root.optJSONArray("sessions") ?: JSONArray())
                if (loadedSessions.isNotEmpty()) {
                    _sessions.value = loadedSessions
                    val activeSess = root.optString("activeSessionId", "")
                    _activeSessionId.value = if (loadedSessions.any { it.id == activeSess }) activeSess else loadedSessions.first().id
                } else {
                    initDefaultSessionLocked()
                }
            }.onFailure {
                initDefaultSessionLocked()
            }
        } else {
            initDefaultSessionLocked()
        }

        if (logsFile.exists()) {
            runCatching {
                val arr = JSONArray(logsFile.readText())
                _requestLogs.value = jsonToLogs(arr)
            }
        }

        if (trainingFile.exists()) {
            runCatching {
                val arr = JSONArray(trainingFile.readText())
                _trainingRecords.value = jsonToTrainingRecords(arr)
            }
        }
    }

    private fun initDefaultConfigLocked() {
        _providers.value = BuiltInPresets.defaultProviders()
        _activeProviderId.value = _providers.value.firstOrNull()?.id
        _promptTemplates.value = BuiltInPresets.defaultPromptTemplates()
        _proxySettings.value = ProxySettings()
        _taskSettings.value = TaskSettings()
        persistConfigLocked()
    }

    private fun initDefaultSessionLocked() {
        val defaultSession = ChatSession(
            id = UUID.randomUUID().toString(),
            title = "新会话",
            messages = emptyList(),
            updatedAt = System.currentTimeMillis()
        )
        _sessions.value = listOf(defaultSession)
        _activeSessionId.value = defaultSession.id
        persistSessionsLocked()
    }

    private fun persistConfigLocked() {
        val root = JSONObject()
        root.put("activeProviderId", _activeProviderId.value ?: "")
        root.put("providers", providersToJson(_providers.value, encryptSecrets = true, maskSecrets = false))
        root.put("promptTemplates", templatesToJson(_promptTemplates.value))
        root.put("proxySettings", proxyToJson(_proxySettings.value, includeToken = true))
        root.put("taskSettings", taskSettingsToJson(_taskSettings.value))
        atomicWrite(configFile, root.toString(2))
    }

    private fun persistSessionsLocked() {
        val root = JSONObject()
        root.put("activeSessionId", _activeSessionId.value ?: "")
        root.put("sessions", sessionsToJson(_sessions.value))
        atomicWrite(sessionsFile, root.toString(2))
    }

    private fun persistLogsLocked() {
        atomicWrite(logsFile, logsToJson(_requestLogs.value).toString())
    }

    private fun persistTrainingLocked() {
        atomicWrite(trainingFile, trainingRecordsToJson(_trainingRecords.value).toString())
    }

    private fun taskSettingsToJson(t: TaskSettings): JSONObject = JSONObject().apply {
        put("defaultGoal", t.defaultGoal)
        put("recordTrainingData", t.recordTrainingData)
        put("aiAllowedScripts", JSONArray().apply { t.aiAllowedScripts.sorted().forEach { put(it) } })
    }

    private fun jsonToTaskSettings(obj: JSONObject): TaskSettings {
        val arr = obj.optJSONArray("aiAllowedScripts") ?: JSONArray()
        val allowed = buildSet {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
        return TaskSettings(
            defaultGoal = obj.optString("defaultGoal", "赢下比赛").ifBlank { "赢下比赛" },
            aiAllowedScripts = allowed,
            recordTrainingData = obj.optBoolean("recordTrainingData", true)
        )
    }

    private fun trainingRecordsToJson(list: List<TrainingRecord>): JSONArray = JSONArray().apply {
        list.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id)
                put("timestamp", r.timestamp)
                put("taskType", r.taskType)
                put("goal", r.goal)
                put("inputContext", r.inputContext)
                put("aiOutput", r.aiOutput)
                put("actionTaken", r.actionTaken)
                put("toolOutput", r.toolOutput)
            })
        }
    }

    private fun jsonToTrainingRecords(arr: JSONArray): List<TrainingRecord> {
        val out = mutableListOf<TrainingRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                TrainingRecord(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    taskType = obj.optString("taskType", "SCRIPT_AGENT"),
                    goal = obj.optString("goal", ""),
                    inputContext = obj.optString("inputContext", ""),
                    aiOutput = obj.optString("aiOutput", ""),
                    actionTaken = obj.optString("actionTaken", ""),
                    toolOutput = obj.optString("toolOutput", "")
                )
            )
        }
        return out
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun providersToJson(
        list: List<AiProviderConfig>,
        encryptSecrets: Boolean,
        maskSecrets: Boolean
    ): JSONArray = JSONArray().apply {
        list.forEach { p ->
            put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("protocol", p.protocol.name)
                put("baseUrl", p.baseUrl)
                put("activeKeyId", p.activeKeyId ?: "")
                put("autoFailover", p.autoFailover)
                put("selectedModel", p.selectedModel)
                put("isBuiltIn", p.isBuiltIn)
                put("localModelPath", p.localModelPath)
                put("models", JSONArray().apply { p.models.forEach { put(it) } })
                put("keys", JSONArray().apply {
                    p.keys.forEach { k ->
                        val secretVal = when {
                            maskSecrets -> SecretMasker.mask(k.secret)
                            encryptSecrets -> cipher.encrypt(k.secret)
                            else -> k.secret
                        }
                        put(JSONObject().apply {
                            put("id", k.id)
                            put("label", k.label)
                            put("secret", secretVal)
                            put("enabled", k.enabled)
                            put("lastStatus", k.lastStatus)
                            put("lastLatencyMs", k.lastLatencyMs)
                        })
                    }
                })
            })
        }
    }

    private fun jsonToProviders(arr: JSONArray, encrypted: Boolean): List<AiProviderConfig> {
        val out = mutableListOf<AiProviderConfig>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val proto = runCatching {
                ApiProtocol.valueOf(obj.optString("protocol", ApiProtocol.OPENAI.name))
            }.getOrDefault(ApiProtocol.OPENAI)
            val modelsArr = obj.optJSONArray("models") ?: JSONArray()
            val models = buildList {
                for (j in 0 until modelsArr.length()) {
                    val m = modelsArr.optString(j, "")
                    if (m.isNotBlank()) add(m)
                }
            }
            val keysArr = obj.optJSONArray("keys") ?: JSONArray()
            val keys = buildList {
                for (j in 0 until keysArr.length()) {
                    val ko = keysArr.optJSONObject(j) ?: continue
                    val rawSecret = ko.optString("secret", "")
                    val plainSecret = if (encrypted) cipher.decrypt(rawSecret) else rawSecret
                    add(
                        ApiKeyEntry(
                            id = ko.optString("id", UUID.randomUUID().toString()),
                            label = ko.optString("label", "Key"),
                            secret = plainSecret,
                            enabled = ko.optBoolean("enabled", true),
                            lastStatus = ko.optString("lastStatus", "未测试"),
                            lastLatencyMs = ko.optLong("lastLatencyMs", 0L)
                        )
                    )
                }
            }
            val activeKeyId = obj.optString("activeKeyId", "").ifBlank { null }
            out.add(
                AiProviderConfig(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    name = obj.optString("name", "Custom"),
                    protocol = proto,
                    baseUrl = obj.optString("baseUrl", ""),
                    keys = keys,
                    activeKeyId = activeKeyId,
                    autoFailover = obj.optBoolean("autoFailover", true),
                    models = models,
                    selectedModel = obj.optString("selectedModel", models.firstOrNull().orEmpty()),
                    isBuiltIn = obj.optBoolean("isBuiltIn", false),
                    localModelPath = obj.optString("localModelPath", "")
                )
            )
        }
        return out
    }

    private fun templatesToJson(list: List<PromptTemplate>): JSONArray = JSONArray().apply {
        list.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id)
                put("name", t.name)
                put("category", t.category)
                put("systemPrompt", t.systemPrompt)
                put("isBuiltIn", t.isBuiltIn)
            })
        }
    }

    private fun jsonToTemplates(arr: JSONArray): List<PromptTemplate> {
        val out = mutableListOf<PromptTemplate>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                PromptTemplate(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    name = obj.optString("name", "模板"),
                    category = obj.optString("category", "通用"),
                    systemPrompt = obj.optString("systemPrompt", ""),
                    isBuiltIn = obj.optBoolean("isBuiltIn", false)
                )
            )
        }
        return out
    }

    private fun proxyToJson(s: ProxySettings, includeToken: Boolean): JSONObject = JSONObject().apply {
        put("enabled", s.enabled)
        put("port", s.port)
        put("requireToken", s.requireToken)
        put("localToken", if (includeToken) s.localToken else "")
    }

    private fun jsonToProxy(obj: JSONObject): ProxySettings = ProxySettings(
        enabled = obj.optBoolean("enabled", true),
        port = obj.optInt("port", 18080),
        requireToken = obj.optBoolean("requireToken", false),
        localToken = obj.optString("localToken", "")
    )

    private fun sessionsToJson(list: List<ChatSession>): JSONArray = JSONArray().apply {
        list.forEach { s ->
            put(JSONObject().apply {
                put("id", s.id)
                put("title", s.title)
                put("updatedAt", s.updatedAt)
                put("messages", JSONArray().apply {
                    s.messages.forEach { m ->
                        put(JSONObject().apply {
                            put("id", m.id)
                            put("role", m.role)
                            put("content", m.content)
                            put("timestamp", m.timestamp)
                            put("providerName", m.providerName)
                            put("modelName", m.modelName)
                            put("latencyMs", m.latencyMs)
                            put("ttftMs", m.ttftMs)
                            put("promptTokens", m.promptTokens)
                            put("completionTokens", m.completionTokens)
                        })
                    }
                })
            })
        }
    }

    private fun jsonToSessions(arr: JSONArray): List<ChatSession> {
        val out = mutableListOf<ChatSession>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
            val msgs = buildList {
                for (j in 0 until msgsArr.length()) {
                    val mo = msgsArr.optJSONObject(j) ?: continue
                    add(
                        ChatMessage(
                            id = mo.optString("id", UUID.randomUUID().toString()),
                            role = mo.optString("role", "user"),
                            content = mo.optString("content", ""),
                            timestamp = mo.optLong("timestamp", System.currentTimeMillis()),
                            providerName = mo.optString("providerName", ""),
                            modelName = mo.optString("modelName", ""),
                            latencyMs = mo.optLong("latencyMs", 0L),
                            ttftMs = mo.optLong("ttftMs", 0L),
                            promptTokens = mo.optInt("promptTokens", 0),
                            completionTokens = mo.optInt("completionTokens", 0)
                        )
                    )
                }
            }
            out.add(
                ChatSession(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    title = obj.optString("title", "新会话"),
                    messages = msgs,
                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }
        return out
    }

    private fun logsToJson(list: List<RequestLogEntry>): JSONArray = JSONArray().apply {
        list.forEach { l ->
            put(JSONObject().apply {
                put("id", l.id)
                put("timestamp", l.timestamp)
                put("source", l.source)
                put("providerName", l.providerName)
                put("keyLabel", l.keyLabel)
                put("model", l.model)
                put("protocol", l.protocol)
                put("statusCode", l.statusCode)
                put("latencyMs", l.latencyMs)
                put("ttftMs", l.ttftMs)
                put("promptTokens", l.promptTokens)
                put("completionTokens", l.completionTokens)
                put("error", l.error ?: "")
            })
        }
    }

    private fun jsonToLogs(arr: JSONArray): List<RequestLogEntry> {
        val out = mutableListOf<RequestLogEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                RequestLogEntry(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    source = obj.optString("source", "UI"),
                    providerName = obj.optString("providerName", ""),
                    keyLabel = obj.optString("keyLabel", ""),
                    model = obj.optString("model", ""),
                    protocol = obj.optString("protocol", ""),
                    statusCode = obj.optInt("statusCode", 0),
                    latencyMs = obj.optLong("latencyMs", 0L),
                    ttftMs = obj.optLong("ttftMs", 0L),
                    promptTokens = obj.optInt("promptTokens", 0),
                    completionTokens = obj.optInt("completionTokens", 0),
                    error = obj.optString("error", "").ifBlank { null }
                )
            )
        }
        return out
    }
}

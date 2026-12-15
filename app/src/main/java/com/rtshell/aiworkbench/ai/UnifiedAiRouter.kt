package com.rtshell.aiworkbench.ai

import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ApiProtocol
import com.rtshell.aiworkbench.data.ConfigRepository
import com.rtshell.aiworkbench.data.RequestLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import java.util.UUID

class UnifiedAiRouter(
    private val repo: ConfigRepository,
    private val openAiAdapter: OpenAiAdapter = OpenAiAdapter(),
    private val anthropicAdapter: AnthropicAdapter = AnthropicAdapter(),
    private val localModelEngine: LocalModelEngine = LocalModelEngine(openAiAdapter)
) {
    fun streamChat(request: AiRequest, source: String = "UI"): Flow<AiStreamEvent> = flow {
        val provider = repo.getActiveProvider() ?: run {
            emit(AiStreamEvent.Error(400, "未配置任何 AI Provider", retryable = false))
            return@flow
        }

        val effectiveModel = request.model.ifBlank { provider.selectedModel }
        if (effectiveModel.isBlank() && provider.protocol != ApiProtocol.LOCAL_GGUF_SLOT) {
            emit(AiStreamEvent.Error(400, "请先选择或填写模型名称", retryable = false))
            return@flow
        }
        val effectiveRequest = request.copy(model = effectiveModel)

        if (provider.protocol == ApiProtocol.LOCAL_GGUF_SLOT) {
            localModelEngine.streamGgufSlot(provider).collect { evt ->
                if (evt is AiStreamEvent.Error) {
                    recordLog(
                        source = source,
                        provider = provider,
                        keyLabel = "local-slot",
                        model = effectiveModel,
                        statusCode = evt.statusCode,
                        latencyMs = 1L,
                        error = evt.message
                    )
                }
                emit(evt)
            }
            return@flow
        }

        val candidates = resolveKeyCandidates(provider)
        if (candidates.isEmpty() && provider.protocol != ApiProtocol.LOCAL_HTTP) {
            val msg = "Provider [${provider.name}] 尚未配置可用的 API Key"
            recordLog(source, provider, "none", effectiveModel, 401, 0L, error = msg)
            emit(AiStreamEvent.Error(401, msg, retryable = false))
            return@flow
        }

        val attempts = if (candidates.isEmpty()) {
            listOf(ApiKeyEntry(id = "local", label = "local", secret = ""))
        } else if (provider.autoFailover) {
            candidates
        } else {
            listOf(candidates.first())
        }

        var lastError: AiStreamEvent.Error? = null

        for ((index, keyEntry) in attempts.withIndex()) {
            var emittedDelta = false
            var completedEvent: AiStreamEvent.Completed? = null
            var errorEvent: AiStreamEvent.Error? = null

            val upstream: Flow<AiStreamEvent> = when (provider.protocol) {
                ApiProtocol.OPENAI -> openAiAdapter.streamChat(
                    baseUrl = provider.baseUrl,
                    apiKey = keyEntry.secret,
                    keyLabel = keyEntry.label,
                    request = effectiveRequest
                )
                ApiProtocol.ANTHROPIC -> anthropicAdapter.streamChat(
                    baseUrl = provider.baseUrl,
                    apiKey = keyEntry.secret,
                    keyLabel = keyEntry.label,
                    request = effectiveRequest
                )
                ApiProtocol.LOCAL_HTTP -> localModelEngine.streamHttpChat(
                    provider = provider,
                    apiKey = keyEntry.secret,
                    keyLabel = keyEntry.label,
                    request = effectiveRequest
                )
                ApiProtocol.LOCAL_GGUF_SLOT -> localModelEngine.streamGgufSlot(provider)
            }

            upstream.collect { evt ->
                when (evt) {
                    is AiStreamEvent.Delta -> {
                        emittedDelta = true
                        emit(evt)
                    }
                    is AiStreamEvent.Completed -> {
                        completedEvent = evt
                    }
                    is AiStreamEvent.Error -> {
                        errorEvent = evt
                    }
                }
            }

            val completed = completedEvent
            if (completed != null) {
                if (keyEntry.id != "local") {
                    repo.updateKey(
                        provider.id,
                        keyEntry.copy(lastStatus = "正常", lastLatencyMs = completed.totalMs)
                    )
                }
                recordLog(
                    source = source,
                    provider = provider,
                    keyLabel = keyEntry.label,
                    model = effectiveModel,
                    statusCode = 200,
                    latencyMs = completed.totalMs,
                    ttftMs = completed.ttftMs,
                    promptTokens = completed.promptTokens,
                    completionTokens = completed.completionTokens
                )
                emit(completed)
                return@flow
            }

            val err = errorEvent ?: AiStreamEvent.Error(500, "未知流式错误", retryable = false)
            lastError = err
            if (keyEntry.id != "local") {
                val statusText = if (err.statusCode > 0) "HTTP ${err.statusCode}" else "连接异常"
                repo.updateKey(provider.id, keyEntry.copy(lastStatus = statusText))
            }
            recordLog(
                source = source,
                provider = provider,
                keyLabel = keyEntry.label,
                model = effectiveModel,
                statusCode = err.statusCode,
                latencyMs = 0L,
                error = err.message
            )

            val canRetryNext = provider.autoFailover && !emittedDelta && err.retryable && index < attempts.lastIndex
            if (!canRetryNext) {
                emit(err)
                return@flow
            }
        }

        emit(lastError ?: AiStreamEvent.Error(500, "所有 Key 均请求失败", retryable = false))
    }

    suspend fun completeChat(request: AiRequest, source: String = "UI"): Result<AiStreamEvent.Completed> {
        var completed: AiStreamEvent.Completed? = null
        var error: AiStreamEvent.Error? = null
        streamChat(request, source).collect { evt ->
            when (evt) {
                is AiStreamEvent.Completed -> completed = evt
                is AiStreamEvent.Error -> error = evt
                is AiStreamEvent.Delta -> Unit
            }
        }
        return completed?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException(error?.message ?: "AI 请求失败"))
    }

    suspend fun testConnection(provider: AiProviderConfig): ConnectionTestResult {
        val activeKey = resolveKeyCandidates(provider).firstOrNull()
        if (provider.protocol != ApiProtocol.LOCAL_HTTP &&
            provider.protocol != ApiProtocol.LOCAL_GGUF_SLOT &&
            activeKey == null
        ) {
            return ConnectionTestResult(
                ok = false,
                latencyMs = 0L,
                statusCode = 401,
                message = "请先添加并启用至少一个 API Key"
            )
        }

        val secret = activeKey?.secret.orEmpty()
        val result = when (provider.protocol) {
            ApiProtocol.OPENAI -> openAiAdapter.testConnection(provider.baseUrl, secret, provider.selectedModel)
            ApiProtocol.ANTHROPIC -> anthropicAdapter.testConnection(provider.baseUrl, secret, provider.selectedModel)
            ApiProtocol.LOCAL_HTTP -> localModelEngine.testHttpConnection(provider, secret)
            ApiProtocol.LOCAL_GGUF_SLOT -> localModelEngine.checkGgufSlot(provider.localModelPath)
        }

        if (activeKey != null) {
            val statusLabel = if (result.ok) "正常" else "HTTP ${result.statusCode}"
            repo.updateKey(
                provider.id,
                activeKey.copy(lastStatus = statusLabel, lastLatencyMs = result.latencyMs)
            )
        }
        return result
    }

    suspend fun fetchModels(provider: AiProviderConfig): Result<List<String>> {
        val activeKey = resolveKeyCandidates(provider).firstOrNull()
        return when (provider.protocol) {
            ApiProtocol.OPENAI -> {
                if (activeKey == null) {
                    Result.failure(IllegalStateException("请先配置 API Key"))
                } else {
                    openAiAdapter.fetchModels(provider.baseUrl, activeKey.secret)
                }
            }
            ApiProtocol.LOCAL_HTTP -> {
                localModelEngine.fetchHttpModels(provider.baseUrl, activeKey?.secret.orEmpty())
            }
            ApiProtocol.ANTHROPIC -> {
                if (activeKey == null) {
                    Result.failure(IllegalStateException("请先配置 API Key"))
                } else {
                    anthropicAdapter.fetchModels(provider.baseUrl, activeKey.secret)
                }
            }
            ApiProtocol.LOCAL_GGUF_SLOT -> {
                val check = localModelEngine.checkGgufSlot(provider.localModelPath)
                if (check.ok) Result.success(listOf(provider.selectedModel.ifBlank { "dedicated-gguf" }))
                else Result.failure(IllegalStateException(check.message))
            }
        }
    }

    private fun resolveKeyCandidates(provider: AiProviderConfig): List<ApiKeyEntry> {
        val enabledKeys = provider.keys.filter { it.enabled && it.secret.isNotBlank() }
        if (enabledKeys.isEmpty()) return emptyList()
        val active = enabledKeys.firstOrNull { it.id == provider.activeKeyId }
        return if (active != null) {
            listOf(active) + enabledKeys.filterNot { it.id == active.id }
        } else {
            enabledKeys
        }
    }

    private fun recordLog(
        source: String,
        provider: AiProviderConfig,
        keyLabel: String,
        model: String,
        statusCode: Int,
        latencyMs: Long,
        ttftMs: Long = 0L,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
        error: String? = null
    ) {
        repo.recordRequestLog(
            RequestLogEntry(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                source = source,
                providerName = provider.name,
                keyLabel = keyLabel,
                model = model,
                protocol = provider.protocol.name,
                statusCode = statusCode,
                latencyMs = latencyMs,
                ttftMs = ttftMs,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                error = error
            )
        )
    }
}

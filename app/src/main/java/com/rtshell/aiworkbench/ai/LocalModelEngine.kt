package com.rtshell.aiworkbench.ai

import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LocalModelEngine(
    private val openAiAdapter: OpenAiAdapter = OpenAiAdapter(),
    private val client: OkHttpClient = OpenAiAdapter.defaultClient()
) {
    fun streamHttpChat(
        provider: AiProviderConfig,
        apiKey: String,
        keyLabel: String,
        request: AiRequest
    ): Flow<AiStreamEvent> {
        return openAiAdapter.streamChat(
            baseUrl = provider.baseUrl,
            apiKey = apiKey,
            keyLabel = keyLabel,
            request = request
        )
    }

    fun streamGgufSlot(provider: AiProviderConfig): Flow<AiStreamEvent> = flow {
        val status = checkGgufSlot(provider.localModelPath)
        emit(
            AiStreamEvent.Error(
                statusCode = if (status.ok) 501 else 404,
                message = status.message,
                retryable = false
            )
        )
    }

    suspend fun fetchHttpModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val openAiResult = openAiAdapter.fetchModels(baseUrl, apiKey)
            if (openAiResult.isSuccess && !openAiResult.getOrNull().isNullOrEmpty()) {
                return@withContext openAiResult
            }
            // Fallback to Ollama /api/tags
            runCatching {
                val base = OpenAiAdapter.normalizeBaseUrl(baseUrl).removeSuffix("/v1")
                val req = Request.Builder()
                    .url("$base/api/tags")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("HTTP ${resp.code} ${resp.message}")
                    }
                    val raw = resp.body?.string().orEmpty()
                    val models = JSONObject(raw).optJSONArray("models") ?: JSONArray()
                    buildList {
                        for (i in 0 until models.length()) {
                            val name = models.optJSONObject(i)?.optString("name", "").orEmpty()
                            if (name.isNotBlank()) add(name)
                        }
                    }.distinct().sorted()
                }
            }.recoverCatching { err ->
                if (openAiResult.isSuccess) emptyList() else throw err
            }
        }

    suspend fun testHttpConnection(provider: AiProviderConfig, apiKey: String): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val openAiTest = openAiAdapter.testConnection(
                baseUrl = provider.baseUrl,
                apiKey = apiKey,
                model = provider.selectedModel
            )
            if (openAiTest.ok) {
                return@withContext openAiTest
            }
            // Try Ollama /api/tags fallback
            val ollamaModels = fetchHttpModels(provider.baseUrl, apiKey)
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (ollamaModels.isSuccess) {
                val list = ollamaModels.getOrDefault(emptyList())
                return@withContext ConnectionTestResult(
                    ok = true,
                    latencyMs = latencyMs,
                    statusCode = 200,
                    message = "本地服务连通正常 (Ollama /api/tags，发现 ${list.size} 个模型)",
                    fetchedModels = list
                )
            }
            openAiTest
        }

    fun checkGgufSlot(localModelPath: String): ConnectionTestResult {
        val trimmed = localModelPath.trim()
        if (trimmed.isEmpty()) {
            return ConnectionTestResult(
                ok = false,
                latencyMs = 1L,
                statusCode = 400,
                message = "未配置 GGUF 模型路径。Phase 2 将支持内置 llama.cpp 离线推理，请先填写 .gguf 文件路径。"
            )
        }
        val file = File(trimmed)
        return when {
            !file.exists() -> ConnectionTestResult(
                ok = false,
                latencyMs = 1L,
                statusCode = 404,
                message = "GGUF 模型文件不存在: $trimmed（Phase 2 预留槽位：就绪后将通过内置 llama.cpp 加载）"
            )
            !file.isFile || !file.canRead() -> ConnectionTestResult(
                ok = false,
                latencyMs = 1L,
                statusCode = 403,
                message = "GGUF 模型文件不可读或无权限: $trimmed（请检查 chmod 权限）"
            )
            else -> {
                val sizeMb = (file.length() / (1024.0 * 1024.0))
                ConnectionTestResult(
                    ok = true,
                    latencyMs = 1L,
                    statusCode = 200,
                    message = String.format(
                        "GGUF 文件校验通过 (%.1f MB): %s。Phase 2 离线推理槽位已就绪，当前推理请使用 Local HTTP (llama-server/Ollama)。",
                        sizeMb,
                        file.name
                    )
                )
            }
        }
    }

    fun supports(protocol: ApiProtocol): Boolean {
        return protocol == ApiProtocol.LOCAL_HTTP || protocol == ApiProtocol.LOCAL_GGUF_SLOT
    }
}

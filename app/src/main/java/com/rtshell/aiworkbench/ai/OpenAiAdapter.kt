package com.rtshell.aiworkbench.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

internal fun JSONObject.optCleanString(key: String, fallback: String = ""): String {
    return if (isNull(key)) fallback else optString(key, fallback)
}

class OpenAiAdapter(
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun normalizeBaseUrl(raw: String): String {
            var cleaned = raw.trim()
            if (cleaned.isEmpty()) return ""
            val embeddedHttp = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(cleaned)
            if (embeddedHttp != null) {
                cleaned = embeddedHttp.value
            } else if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                val lower = cleaned.lowercase()
                val isLocal = lower.startsWith("localhost") ||
                    lower.startsWith("127.") ||
                    lower.startsWith("10.") ||
                    lower.startsWith("192.168.") ||
                    Regex("""^172\.(1[6-9]|2\d|3[0-1])\.""").containsMatchIn(lower)
                cleaned = if (isLocal) "http://$cleaned" else "https://$cleaned"
            }
            return cleaned.trimEnd('/', ' ', '\t', '\r', '\n', ')', ']', '"', '\'')
        }

        fun isValidHttpUrl(raw: String): Boolean {
            val normalized = normalizeBaseUrl(raw)
            return normalized.isNotEmpty() && normalized.toHttpUrlOrNull() != null
        }

        fun candidateModelsUrls(baseUrl: String): List<String> {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isEmpty()) return emptyList()
            val out = linkedSetOf<String>()
            out.add(modelsUrl(normalized))
            if (!normalized.endsWith("/models")) {
                out.add("$normalized/models")
            }
            val parsed = normalized.toHttpUrlOrNull()
            if (parsed != null) {
                val defaultPort = HttpUrl.defaultPort(parsed.scheme)
                val portPart = if (parsed.port != defaultPort) ":${parsed.port}" else ""
                val origin = "${parsed.scheme}://${parsed.host}$portPart"
                val path = parsed.encodedPath.trimEnd('/')
                if (path.isNotEmpty() && path != "/v1") {
                    out.add("$origin/v1/models")
                }
            }
            return out.toList()
        }

        fun parseModelsResponse(raw: String): List<String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed.startsWith("<") || trimmed.contains("<html", ignoreCase = true)) {
                error("接口返回了 HTML 网页而非 JSON，请确认厂商链接为 API 地址而非官网首页")
            }
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                return extractIdsFromJsonArray(arr)
            }
            val obj = JSONObject(trimmed)
            val directArr = obj.optJSONArray("data")
                ?: obj.optJSONArray("models")
                ?: obj.optJSONArray("result")
            if (directArr != null) {
                return extractIdsFromJsonArray(directArr)
            }
            val nestedObj = obj.optJSONObject("data")
            val nestedArr = nestedObj?.optJSONArray("data")
                ?: nestedObj?.optJSONArray("models")
                ?: nestedObj?.optJSONArray("list")
                ?: JSONArray()
            return extractIdsFromJsonArray(nestedArr)
        }

        private fun extractIdsFromJsonArray(arr: JSONArray): List<String> {
            return buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    val id = when (item) {
                        is String -> item
                        is JSONObject -> item.optCleanString(
                            "id",
                            item.optCleanString("model", item.optCleanString("name", ""))
                        )
                        else -> ""
                    }.trim()
                    if (id.isNotBlank()) add(id)
                }
            }.distinct().sorted()
        }

        fun chatCompletionsUrl(baseUrl: String): String {
            val base = normalizeBaseUrl(baseUrl)
            return when {
                base.endsWith("/chat/completions") -> base
                base.matches(Regex(".*/v\\d+")) -> "$base/chat/completions"
                else -> "$base/v1/chat/completions"
            }
        }

        fun modelsUrl(baseUrl: String): String {
            val base = normalizeBaseUrl(baseUrl)
            return when {
                base.endsWith("/models") -> base
                base.endsWith("/chat/completions") -> base.removeSuffix("/chat/completions") + "/models"
                base.matches(Regex(".*/v\\d+")) -> "$base/models"
                else -> "$base/v1/models"
            }
        }

        fun isRetryableStatus(code: Int): Boolean {
            return code == 401 || code == 403 || code == 429 || code >= 500
        }
    }

    fun streamChat(
        baseUrl: String,
        apiKey: String,
        keyLabel: String,
        request: AiRequest
    ): Flow<AiStreamEvent> = flow {
        val url = chatCompletionsUrl(baseUrl)
        val payload = buildChatPayload(request, includeStreamOptions = request.stream)
        val firstAttempt = executeChatRequest(url, apiKey, keyLabel, request, payload) { emit(it) }
        if (firstAttempt == ChatAttemptResult.RETRY_WITHOUT_STREAM_OPTIONS) {
            val fallbackPayload = buildChatPayload(request, includeStreamOptions = false)
            executeChatRequest(url, apiKey, keyLabel, request, fallbackPayload) { emit(it) }
        }
    }.flowOn(Dispatchers.IO)

    private enum class ChatAttemptResult {
        DONE,
        RETRY_WITHOUT_STREAM_OPTIONS
    }

    private suspend fun executeChatRequest(
        url: String,
        apiKey: String,
        keyLabel: String,
        request: AiRequest,
        payload: JSONObject,
        emitEvent: suspend (AiStreamEvent) -> Unit
    ): ChatAttemptResult {
        val httpReqBuilder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
            .header("Accept", if (request.stream) "text/event-stream" else "application/json")
        if (apiKey.isNotBlank()) {
            httpReqBuilder.header("Authorization", "Bearer $apiKey")
        }

        val startNs = System.nanoTime()
        try {
            client.newCall(httpReqBuilder.build()).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val errMsg = extractErrorMessage(errBody).ifBlank { "HTTP $code ${resp.message}" }
                    if (code == 400 && request.stream && payload.has("stream_options") &&
                        (errBody.contains("stream_options", ignoreCase = true) ||
                            errMsg.contains("stream_options", ignoreCase = true))
                    ) {
                        return ChatAttemptResult.RETRY_WITHOUT_STREAM_OPTIONS
                    }
                    emitEvent(AiStreamEvent.Error(code, errMsg, isRetryableStatus(code)))
                    return ChatAttemptResult.DONE
                }

                val body = resp.body ?: run {
                    emitEvent(AiStreamEvent.Error(code, "Empty response body", true))
                    return ChatAttemptResult.DONE
                }

                if (!request.stream) {
                    val raw = body.string()
                    val obj = JSONObject(raw)
                    val choices = obj.optJSONArray("choices")
                    val text = choices?.optJSONObject(0)?.optJSONObject("message")?.optCleanString("content", "").orEmpty()
                    val usage = obj.optJSONObject("usage")
                    val promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0
                    val completionTokens = usage?.optInt("completion_tokens", 0) ?: 0
                    val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    if (text.isNotEmpty()) {
                        emitEvent(AiStreamEvent.Delta(text))
                    }
                    emitEvent(
                        AiStreamEvent.Completed(
                            fullText = text,
                            ttftMs = totalMs,
                            totalMs = totalMs,
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            keyLabel = keyLabel
                        )
                    )
                    return ChatAttemptResult.DONE
                }

                val sb = StringBuilder()
                var firstTokenMs = 0L
                var promptTokens = 0
                var completionTokens = 0

                BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || !trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]") break

                        val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val usage = chunk.optJSONObject("usage")
                        if (usage != null) {
                            if (usage.has("prompt_tokens")) promptTokens = usage.optInt("prompt_tokens", promptTokens)
                            if (usage.has("completion_tokens")) completionTokens = usage.optInt("completion_tokens", completionTokens)
                        }
                        val choices = chunk.optJSONArray("choices") ?: continue
                        if (choices.length() == 0) continue
                        val deltaObj = choices.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        val content = deltaObj.optCleanString("content", "")
                        if (content.isNotEmpty()) {
                            if (firstTokenMs == 0L) {
                                firstTokenMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                            }
                            sb.append(content)
                            emitEvent(AiStreamEvent.Delta(content))
                        }
                    }
                }

                val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val finalTtft = if (firstTokenMs > 0L) firstTokenMs else totalMs
                emitEvent(
                    AiStreamEvent.Completed(
                        fullText = sb.toString(),
                        ttftMs = finalTtft,
                        totalMs = totalMs,
                        promptTokens = promptTokens,
                        completionTokens = completionTokens,
                        keyLabel = keyLabel
                    )
                )
            }
        } catch (e: Exception) {
            emitEvent(AiStreamEvent.Error(0, e.message ?: "请求失败", retryable = true))
        }
        return ChatAttemptResult.DONE
    }

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
            if (!isValidHttpUrl(normalized)) {
                error("厂商链接格式无效，请填写以 http:// 或 https:// 开头的 API 地址")
            }
            val candidates = candidateModelsUrls(normalized)
            var lastError: Throwable? = null
            var emptySuccess: List<String>? = null

            for (url in candidates) {
                val res = executeModelsRequest(url, apiKey)
                if (res.isSuccess) {
                    val list = res.getOrThrow()
                    if (list.isNotEmpty()) return@runCatching list
                    if (emptySuccess == null) emptySuccess = list
                } else {
                    lastError = res.exceptionOrNull()
                }
            }
            if (emptySuccess != null) return@runCatching emptySuccess
            val errMsg = lastError?.message.orEmpty()
            if (errMsg.startsWith("HTTP 404") || errMsg.startsWith("HTTP 405")) {
                error("该厂商未开放 /models 接口 ($errMsg)，请点击「手动添加模型」")
            }
            throw (lastError ?: IllegalStateException("拉取模型失败"))
        }
    }

    private fun executeModelsRequest(url: String, apiKey: String): Result<List<String>> = runCatching {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = extractErrorMessage(resp.body?.string().orEmpty())
                error("HTTP ${resp.code}: ${err.ifBlank { resp.message }}")
            }
            val raw = resp.body?.string().orEmpty()
            parseModelsResponse(raw)
        }
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val normalized = normalizeBaseUrl(baseUrl)
            if (!isValidHttpUrl(normalized)) {
                return@withContext ConnectionTestResult(
                    ok = false,
                    latencyMs = 1L,
                    statusCode = 0,
                    message = "厂商链接格式无效，请填写以 http:// 或 https:// 开头的 API 地址"
                )
            }
            try {
                val reqBuilder = Request.Builder()
                    .url(modelsUrl(normalized))
                    .header("Accept", "application/json")
                    .get()
                if (apiKey.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer $apiKey")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty()
                        val parsed = runCatching { parseModelsResponse(raw) }
                        if (parsed.isSuccess) {
                            val models = parsed.getOrThrow()
                            return@withContext ConnectionTestResult(
                                ok = true,
                                latencyMs = latencyMs,
                                statusCode = resp.code,
                                message = "连接成功，获取到 ${models.size} 个模型",
                                fetchedModels = models
                            )
                        }
                        if (model.isNotBlank()) {
                            return@withContext testViaChatFallback(normalized, apiKey, model, startNs)
                        }
                        return@withContext ConnectionTestResult(
                            ok = false,
                            latencyMs = latencyMs,
                            statusCode = resp.code,
                            message = parsed.exceptionOrNull()?.message
                                ?: "该地址返回了网页(HTML)而非 API JSON，请检查厂商链接是否正确"
                        )
                    }

                    // Some OpenAI relays disable /models (404/405); fallback to tiny chat request
                    if ((resp.code == 404 || resp.code == 405) && model.isNotBlank()) {
                        return@withContext testViaChatFallback(normalized, apiKey, model, startNs)
                    }

                    val err = extractErrorMessage(resp.body?.string().orEmpty())
                    ConnectionTestResult(
                        ok = false,
                        latencyMs = latencyMs,
                        statusCode = resp.code,
                        message = err.ifBlank { "HTTP ${resp.code} ${resp.message}" }
                    )
                }
            } catch (e: Exception) {
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                ConnectionTestResult(
                    ok = false,
                    latencyMs = latencyMs,
                    statusCode = 0,
                    message = e.message ?: "连接异常"
                )
            }
        }

    private fun testViaChatFallback(
        baseUrl: String,
        apiKey: String,
        model: String,
        startNs: Long
    ): ConnectionTestResult {
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 1)
            put("stream", false)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", "ping")
                })
            })
        }
        val reqBuilder = Request.Builder()
            .url(chatCompletionsUrl(baseUrl))
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            return if (resp.isSuccessful) {
                ConnectionTestResult(
                    ok = true,
                    latencyMs = latencyMs,
                    statusCode = resp.code,
                    message = "对话接口连通正常"
                )
            } else {
                val err = extractErrorMessage(resp.body?.string().orEmpty())
                ConnectionTestResult(
                    ok = false,
                    latencyMs = latencyMs,
                    statusCode = resp.code,
                    message = err.ifBlank { "HTTP ${resp.code} ${resp.message}" }
                )
            }
        }
    }

    private fun buildChatPayload(request: AiRequest, includeStreamOptions: Boolean = request.stream): JSONObject {
        val msgs = JSONArray()
        if (request.systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().apply {
                put("role", "system")
                put("content", request.systemPrompt)
            })
        }
        val imageB64 = request.imageBase64?.takeIf { it.isNotBlank() }
        val lastUserIdx = if (imageB64 != null) {
            request.messages.indexOfLast { it.first == "user" }
        } else {
            -1
        }
        request.messages.forEachIndexed { idx, (role, content) ->
            if (imageB64 != null && idx == lastUserIdx) {
                val contentArr = JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", content)
                    })
                    put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().put("url", "data:${request.imageMimeType};base64,$imageB64"))
                    })
                }
                msgs.put(JSONObject().apply {
                    put("role", role)
                    put("content", contentArr)
                })
            } else {
                msgs.put(JSONObject().apply {
                    put("role", role)
                    put("content", content)
                })
            }
        }
        if (imageB64 != null && lastUserIdx == -1) {
            val contentArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().put("url", "data:${request.imageMimeType};base64,$imageB64"))
                })
            }
            msgs.put(JSONObject().apply {
                put("role", "user")
                put("content", contentArr)
            })
        }
        return JSONObject().apply {
            put("model", request.model)
            put("messages", msgs)
            put("temperature", request.temperature)
            put("max_tokens", request.maxTokens)
            put("stream", request.stream)
            if (request.stream && includeStreamOptions) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
            if (request.jsonMode) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optCleanString("message", "").orEmpty()
                .ifBlank { obj.optCleanString("message", "") }
        }.getOrDefault(body.take(200))
    }
}

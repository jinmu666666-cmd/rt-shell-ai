package com.rtshell.aiworkbench.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class AnthropicAdapter(
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_VERSION = "2023-06-01"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun messagesUrl(baseUrl: String): String {
            val base = OpenAiAdapter.normalizeBaseUrl(baseUrl)
            return when {
                base.endsWith("/v1/messages") -> base
                base.endsWith("/v1") -> "$base/messages"
                else -> "$base/v1/messages"
            }
        }

        fun modelsUrl(baseUrl: String): String {
            val base = OpenAiAdapter.normalizeBaseUrl(baseUrl)
            return when {
                base.endsWith("/models") -> base
                base.endsWith("/v1/messages") -> base.removeSuffix("/messages") + "/models"
                base.endsWith("/v1") -> "$base/models"
                else -> "$base/v1/models"
            }
        }
    }

    fun streamChat(
        baseUrl: String,
        apiKey: String,
        keyLabel: String,
        request: AiRequest
    ): Flow<AiStreamEvent> = flow {
        val url = messagesUrl(baseUrl)
        val payload = buildMessagesPayload(request)
        val httpReq = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
            .header("x-api-key", apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("Accept", if (request.stream) "text/event-stream" else "application/json")
            .build()

        val startNs = System.nanoTime()
        try {
            client.newCall(httpReq).execute().use { resp ->
                val code = resp.code
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val errMsg = extractErrorMessage(errBody).ifBlank { "HTTP $code ${resp.message}" }
                    emit(AiStreamEvent.Error(code, errMsg, OpenAiAdapter.isRetryableStatus(code)))
                    return@flow
                }

                val body = resp.body ?: run {
                    emit(AiStreamEvent.Error(code, "Empty response body", true))
                    return@flow
                }

                if (!request.stream) {
                    val obj = JSONObject(body.string())
                    val contentArr = obj.optJSONArray("content") ?: JSONArray()
                    val text = buildString {
                        for (i in 0 until contentArr.length()) {
                            val item = contentArr.optJSONObject(i) ?: continue
                            if (item.optCleanString("type") == "text") {
                                append(item.optCleanString("text", ""))
                            }
                        }
                    }
                    val usage = obj.optJSONObject("usage")
                    val promptTokens = usage?.optInt("input_tokens", 0) ?: 0
                    val completionTokens = usage?.optInt("output_tokens", 0) ?: 0
                    val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    if (text.isNotEmpty()) {
                        emit(AiStreamEvent.Delta(text))
                    }
                    emit(
                        AiStreamEvent.Completed(
                            fullText = text,
                            ttftMs = totalMs,
                            totalMs = totalMs,
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            keyLabel = keyLabel
                        )
                    )
                    return@flow
                }

                val sb = StringBuilder()
                var firstTokenMs = 0L
                var promptTokens = 0
                var completionTokens = 0
                var currentEvent = ""

                BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) {
                            currentEvent = ""
                            continue
                        }
                        if (trimmed.startsWith("event:")) {
                            currentEvent = trimmed.removePrefix("event:").trim()
                            continue
                        }
                        if (!trimmed.startsWith("data:")) continue

                        val data = trimmed.removePrefix("data:").trim()
                        val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        val eventType = obj.optString("type", currentEvent)

                        when (eventType) {
                            "message_start" -> {
                                val usage = obj.optJSONObject("message")?.optJSONObject("usage")
                                if (usage != null) {
                                    promptTokens = usage.optInt("input_tokens", promptTokens)
                                }
                            }
                            "content_block_delta" -> {
                                val delta = obj.optJSONObject("delta")
                                val text = delta?.optCleanString("text", "").orEmpty()
                                if (text.isNotEmpty()) {
                                    if (firstTokenMs == 0L) {
                                        firstTokenMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                                    }
                                    sb.append(text)
                                    emit(AiStreamEvent.Delta(text))
                                }
                            }
                            "message_delta" -> {
                                val usage = obj.optJSONObject("usage")
                                if (usage != null) {
                                    completionTokens = usage.optInt("output_tokens", completionTokens)
                                }
                            }
                            "error" -> {
                                val errMsg = obj.optJSONObject("error")?.optCleanString("message", "Anthropic stream error")
                                    ?: "Anthropic stream error"
                                emit(AiStreamEvent.Error(500, errMsg, retryable = true))
                                return@flow
                            }
                            "message_stop" -> break
                        }
                    }
                }

                val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val finalTtft = if (firstTokenMs > 0L) firstTokenMs else totalMs
                emit(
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
            emit(AiStreamEvent.Error(0, e.message ?: "Anthropic 请求失败", retryable = true))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = OpenAiAdapter.normalizeBaseUrl(baseUrl)
            if (!OpenAiAdapter.isValidHttpUrl(normalized)) {
                error("厂商链接格式无效，请填写以 http:// 或 https:// 开头的 API 地址")
            }
            val urls = (listOf(modelsUrl(normalized)) + OpenAiAdapter.candidateModelsUrls(normalized)).distinct()
            var lastError: Throwable? = null

            for (url in urls) {
                val first = executeModelsRequest(url, apiKey, useBearer = false)
                if (first.isSuccess) {
                    val list = first.getOrThrow()
                    if (list.isNotEmpty()) return@runCatching list
                } else {
                    lastError = first.exceptionOrNull()
                    val msg = lastError?.message.orEmpty()
                    if ((msg.startsWith("HTTP 401") || msg.startsWith("HTTP 403")) && apiKey.isNotBlank()) {
                        val bearerRes = executeModelsRequest(url, apiKey, useBearer = true)
                        if (bearerRes.isSuccess) {
                            val list = bearerRes.getOrThrow()
                            if (list.isNotEmpty()) return@runCatching list
                        } else {
                            lastError = bearerRes.exceptionOrNull()
                        }
                    }
                }
            }

            val errMsg = lastError?.message.orEmpty()
            if (errMsg.startsWith("HTTP 404") || errMsg.startsWith("HTTP 405")) {
                error("该厂商未开放 /models 接口 ($errMsg)，请点击「手动添加模型」")
            }
            throw (lastError ?: IllegalStateException("拉取模型失败"))
        }
    }

    private fun executeModelsRequest(url: String, apiKey: String, useBearer: Boolean): Result<List<String>> = runCatching {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("anthropic-version", ANTHROPIC_VERSION)
            .get()
        if (useBearer) {
            builder.header("Authorization", "Bearer $apiKey")
        } else {
            builder.header("x-api-key", apiKey)
        }
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = extractErrorMessage(resp.body?.string().orEmpty())
                error("HTTP ${resp.code}: ${err.ifBlank { resp.message }}")
            }
            val raw = resp.body?.string().orEmpty()
            OpenAiAdapter.parseModelsResponse(raw)
        }
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            try {
                val testModel = model.ifBlank { "claude-3-5-haiku-20241022" }
                val payload = JSONObject().apply {
                    put("model", testModel)
                    put("max_tokens", 1)
                    put("stream", false)
                    put("messages", JSONArray().apply {
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", "ping")
                        })
                    })
                }
                val req = Request.Builder()
                    .url(messagesUrl(baseUrl))
                    .post(payload.toString().toRequestBody(JSON_MEDIA))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .build()

                client.newCall(req).execute().use { resp ->
                    val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    if (resp.isSuccessful) {
                        ConnectionTestResult(
                            ok = true,
                            latencyMs = latencyMs,
                            statusCode = resp.code,
                            message = "Anthropic 连通正常"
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

    private fun buildMessagesPayload(request: AiRequest): JSONObject {
        val msgs = JSONArray()
        val imageB64 = request.imageBase64?.takeIf { it.isNotBlank() }
        val lastUserIdx = if (imageB64 != null) {
            request.messages.indexOfLast { it.first != "assistant" }
        } else {
            -1
        }
        request.messages.forEachIndexed { idx, (role, content) ->
            val mappedRole = if (role == "assistant") "assistant" else "user"
            if (imageB64 != null && idx == lastUserIdx) {
                val contentArr = JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "image")
                        put("source", JSONObject().apply {
                            put("type", "base64")
                            put("media_type", request.imageMimeType)
                            put("data", imageB64)
                        })
                    })
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", content)
                    })
                }
                msgs.put(JSONObject().apply {
                    put("role", mappedRole)
                    put("content", contentArr)
                })
            } else {
                msgs.put(JSONObject().apply {
                    put("role", mappedRole)
                    put("content", content)
                })
            }
        }
        if (imageB64 != null && lastUserIdx == -1) {
            val contentArr = JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "image")
                    put("source", JSONObject().apply {
                        put("type", "base64")
                        put("media_type", request.imageMimeType)
                        put("data", imageB64)
                    })
                })
            }
            msgs.put(JSONObject().apply {
                put("role", "user")
                put("content", contentArr)
            })
        }
        val sysPrompt = buildString {
            if (request.systemPrompt.isNotBlank()) {
                append(request.systemPrompt.trim())
            }
            if (request.jsonMode) {
                if (isNotEmpty()) append("\n\n")
                append("IMPORTANT: Respond strictly with a valid JSON object only, without markdown code fences.")
            }
        }
        return JSONObject().apply {
            put("model", request.model)
            put("max_tokens", request.maxTokens)
            put("temperature", request.temperature)
            put("stream", request.stream)
            if (sysPrompt.isNotBlank()) {
                put("system", sysPrompt)
            }
            put("messages", msgs)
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

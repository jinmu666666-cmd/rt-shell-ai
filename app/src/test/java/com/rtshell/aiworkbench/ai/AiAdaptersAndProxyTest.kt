package com.rtshell.aiworkbench.ai

import com.rtshell.aiworkbench.data.AiProviderConfig
import com.rtshell.aiworkbench.data.ApiKeyEntry
import com.rtshell.aiworkbench.data.ApiProtocol
import com.rtshell.aiworkbench.data.Base64FallbackCipher
import com.rtshell.aiworkbench.data.ConfigRepository
import com.rtshell.aiworkbench.data.ProxySettings
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiAdaptersAndProxyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun openAiUrlNormalizationAndStreamingWorks() = runBlocking {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiAdapter.chatCompletionsUrl("https://api.openai.com/")
        )
        assertEquals(
            "https://relay.example.com/v1/chat/completions",
            OpenAiAdapter.chatCompletionsUrl("https://relay.example.com/v1")
        )
        assertEquals(
            "https://api.openai.com/v1/models",
            OpenAiAdapter.modelsUrl("https://api.openai.com/v1/")
        )

        val sseBody = """
            data: {"choices":[{"delta":{"content":"Hello "}}]}
            
            data: {"choices":[{"delta":{"content":"World"}}]}
            
            data: {"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":5}}
            
            data: [DONE]
            
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val adapter = OpenAiAdapter()
        val events = adapter.streamChat(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            keyLabel = "Primary",
            request = AiRequest(
                messages = listOf("user" to "hi"),
                model = "gpt-4o-mini",
                stream = true,
                jsonMode = true
            )
        ).toList()

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test", recorded.getHeader("Authorization"))
        val reqJson = JSONObject(recorded.body.readUtf8())
        assertEquals("json_object", reqJson.getJSONObject("response_format").getString("type"))

        val deltas = events.filterIsInstance<AiStreamEvent.Delta>().joinToString("") { it.text }
        assertEquals("Hello World", deltas)
        val completed = events.filterIsInstance<AiStreamEvent.Completed>().single()
        assertEquals("Hello World", completed.fullText)
        assertEquals(10, completed.promptTokens)
        assertEquals(5, completed.completionTokens)
        assertEquals("Primary", completed.keyLabel)
    }

    @Test
    fun anthropicSseStreamingParsesTokensAndHeaders() = runBlocking {
        val sse = """
            event: message_start
            data: {"type":"message_start","message":{"usage":{"input_tokens":18}}}
            
            event: content_block_delta
            data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Claude "}}
            
            event: content_block_delta
            data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"OK"}}
            
            event: message_delta
            data: {"type":"message_delta","usage":{"output_tokens":7}}
            
            event: message_stop
            data: {"type":"message_stop"}
            
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(sse)
        )

        val adapter = AnthropicAdapter()
        val events = adapter.streamChat(
            baseUrl = server.url("/").toString(),
            apiKey = "sk-ant-123",
            keyLabel = "AntKey",
            request = AiRequest(
                messages = listOf("user" to "ping"),
                systemPrompt = "Be concise",
                model = "claude-3-7-sonnet-20250219",
                stream = true
            )
        ).toList()

        val recorded = server.takeRequest()
        assertEquals("/v1/messages", recorded.path)
        assertEquals("sk-ant-123", recorded.getHeader("x-api-key"))
        assertEquals("2023-06-01", recorded.getHeader("anthropic-version"))

        val completed = events.filterIsInstance<AiStreamEvent.Completed>().single()
        assertEquals("Claude OK", completed.fullText)
        assertEquals(18, completed.promptTokens)
        assertEquals(7, completed.completionTokens)
    }

    @Test
    fun routerAutoFailoverAcrossKeysAndLogsMetrics() = runBlocking {
        val repo = ConfigRepository(tempFolder.newFolder("router"), Base64FallbackCipher())
        val provider = AiProviderConfig(
            id = "test-openai",
            name = "TestOpenAI",
            protocol = ApiProtocol.OPENAI,
            baseUrl = server.url("/v1").toString(),
            keys = listOf(
                ApiKeyEntry(id = "k1", label = "BadKey", secret = "sk-bad"),
                ApiKeyEntry(id = "k2", label = "GoodKey", secret = "sk-good")
            ),
            activeKeyId = "k1",
            autoFailover = true,
            models = listOf("gpt-4o-mini"),
            selectedModel = "gpt-4o-mini"
        )
        repo.upsertProvider(provider)
        repo.selectProvider("test-openai")

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Invalid key"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":"Failover Success"}}],"usage":{"prompt_tokens":4,"completion_tokens":2}}"""
            )
        )

        val router = UnifiedAiRouter(repo)
        val res = router.completeChat(
            AiRequest(messages = listOf("user" to "hello"), stream = false),
            source = "UI"
        )

        assertTrue(res.isSuccess)
        assertEquals("Failover Success", res.getOrThrow().fullText)
        assertEquals("GoodKey", res.getOrThrow().keyLabel)
        assertEquals(2, repo.requestLogs.value.size)
        assertEquals(200, repo.requestLogs.value[0].statusCode)
        assertEquals(401, repo.requestLogs.value[1].statusCode)
    }

    @Test
    fun localModelEngineSupportsOllamaTagsAndGgufSlotCheck() = runBlocking {
        // /v1/models fails with 404, /api/tags succeeds
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"models":[{"name":"qwen2.5-coder:7b"},{"name":"llama3.1:8b"}]}"""
            )
        )

        val engine = LocalModelEngine()
        val modelsRes = engine.fetchHttpModels(server.url("/").toString(), "")
        assertTrue(modelsRes.isSuccess)
        assertEquals(listOf("llama3.1:8b", "qwen2.5-coder:7b"), modelsRes.getOrThrow())

        // GGUF slot check
        val missing = engine.checkGgufSlot(tempFolder.root.absolutePath + "/missing.gguf")
        assertFalse(missing.ok)

        val ggufFile = tempFolder.newFile("test-model.gguf").apply { writeBytes(ByteArray(1024)) }
        val ready = engine.checkGgufSlot(ggufFile.absolutePath)
        assertTrue(ready.ok)
        assertTrue(ready.message.contains("Phase 2"))
    }

    @Test
    fun localProxyServerHandlesHealthModelsAndChatCompletions() = runBlocking {
        val repo = ConfigRepository(tempFolder.newFolder("proxy"), Base64FallbackCipher())
        repo.upsertProvider(
            AiProviderConfig(
                id = "proxy-provider",
                name = "MockOpenAI",
                protocol = ApiProtocol.OPENAI,
                baseUrl = server.url("/v1").toString(),
                keys = listOf(ApiKeyEntry(id = "k1", label = "ProxyKey", secret = "sk-proxy")),
                activeKeyId = "k1",
                models = listOf("gpt-4o-mini"),
                selectedModel = "gpt-4o-mini"
            )
        )
        repo.selectProvider("proxy-provider")
        repo.updateProxySettings(ProxySettings(enabled = true, port = 0, requireToken = true, localToken = "secret-local"))

        val router = UnifiedAiRouter(repo)
        val proxy = LocalProxyServer(repo, router)
        val started = proxy.start(0)
        assertTrue(started.isSuccess)
        assertTrue(proxy.isRunning.value)
        val addr = proxy.boundAddress.value
        assertTrue(addr.startsWith("127.0.0.1:"))

        try {
            val http = OkHttpClient()
            // 1. /health
            http.newCall(Request.Builder().url("http://$addr/health").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val json = JSONObject(resp.body!!.string())
                assertEquals("ok", json.getString("status"))
            }

            // 2. Unauthorized /v1/models
            http.newCall(Request.Builder().url("http://$addr/v1/models").get().build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 3. Authorized /v1/models
            http.newCall(
                Request.Builder()
                    .url("http://$addr/v1/models")
                    .header("Authorization", "Bearer secret-local")
                    .get()
                    .build()
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = resp.body!!.string()
                assertTrue(body.contains("gpt-4o-mini"))
            }

            // 4. POST /v1/chat/completions (non-stream)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"Proxy reply"}}],"usage":{"prompt_tokens":3,"completion_tokens":2}}"""
                )
            )
            val chatReq = """{"model":"gpt-4o-mini","stream":false,"messages":[{"role":"user","content":"ping"}]}"""
            http.newCall(
                Request.Builder()
                    .url("http://$addr/v1/chat/completions")
                    .header("Authorization", "Bearer secret-local")
                    .post(chatReq.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val obj = JSONObject(resp.body!!.string())
                val content = obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                assertEquals("Proxy reply", content)
            }
            assertEquals("PROXY", repo.requestLogs.value.first().source)
        } finally {
            proxy.stop()
            assertFalse(proxy.isRunning.value)
        }
    }

    @Test
    fun openAiAndAnthropicMultimodalPayloadsIncludeImageBase64() = runBlocking {
        // 1. OpenAI multimodal
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":"Saw screen"}}],"usage":{"prompt_tokens":20,"completion_tokens":4}}"""
            )
        )
        val openAi = OpenAiAdapter()
        val openAiEvents = openAi.streamChat(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-vision",
            keyLabel = "VisionKey",
            request = AiRequest(
                messages = listOf("user" to "What is on screen?"),
                model = "gpt-4o",
                stream = false,
                imageBase64 = "QUJDREVGRw==",
                imageMimeType = "image/jpeg"
            )
        ).toList()
        assertEquals("Saw screen", openAiEvents.filterIsInstance<AiStreamEvent.Completed>().single().fullText)

        val openAiReq = JSONObject(server.takeRequest().body.readUtf8())
        val openAiContent = openAiReq.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("text", openAiContent.getJSONObject(0).getString("type"))
        assertEquals("What is on screen?", openAiContent.getJSONObject(0).getString("text"))
        assertEquals("image_url", openAiContent.getJSONObject(1).getString("type"))
        assertEquals(
            "data:image/jpeg;base64,QUJDREVGRw==",
            openAiContent.getJSONObject(1).getJSONObject("image_url").getString("url")
        )

        // 2. Anthropic multimodal
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"content":[{"type":"text","text":"Claude saw screen"}],"usage":{"input_tokens":22,"output_tokens":5}}"""
            )
        )
        val anthropic = AnthropicAdapter()
        val antEvents = anthropic.streamChat(
            baseUrl = server.url("/").toString(),
            apiKey = "sk-ant-vision",
            keyLabel = "AntVision",
            request = AiRequest(
                messages = listOf("user" to "Tap settings"),
                model = "claude-3-7-sonnet-20250219",
                stream = false,
                imageBase64 = "UE5HREFUQQ==",
                imageMimeType = "image/png"
            )
        ).toList()
        assertEquals("Claude saw screen", antEvents.filterIsInstance<AiStreamEvent.Completed>().single().fullText)

        val antReq = JSONObject(server.takeRequest().body.readUtf8())
        val antContent = antReq.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("image", antContent.getJSONObject(0).getString("type"))
        val src = antContent.getJSONObject(0).getJSONObject("source")
        assertEquals("base64", src.getString("type"))
        assertEquals("image/png", src.getString("media_type"))
        assertEquals("UE5HREFUQQ==", src.getString("data"))
        assertEquals("text", antContent.getJSONObject(1).getString("type"))
        assertEquals("Tap settings", antContent.getJSONObject(1).getString("text"))
    }

    @Test
    fun normalizeBaseUrl_stripsUcPrefixAndAddsScheme_andAnthropicFetchesModels() = runBlocking {
        assertEquals(
            "https://api.example.com/v1",
            OpenAiAdapter.normalizeBaseUrl("UCFP:bc4f4b8f-c740-4cd6-fe9f-9cbf5d7d5e1e:https://api.example.com/v1/")
        )
        assertEquals(
            "https://api.openai.com/v1",
            OpenAiAdapter.normalizeBaseUrl("api.openai.com/v1")
        )
        assertEquals(
            "http://127.0.0.1:11434",
            OpenAiAdapter.normalizeBaseUrl("127.0.0.1:11434/")
        )

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"id":"claude-3-7-sonnet-20250219"},{"id":"claude-3-5-haiku-20241022"}]}"""
            )
        )
        val anthropic = AnthropicAdapter()
        val fetched = anthropic.fetchModels(server.url("/").toString(), "sk-ant-models")
        assertTrue(fetched.isSuccess)
        assertEquals(
            listOf("claude-3-5-haiku-20241022", "claude-3-7-sonnet-20250219"),
            fetched.getOrThrow()
        )
        val req = server.takeRequest()
        assertEquals("/v1/models", req.path)
        assertEquals("sk-ant-models", req.getHeader("x-api-key"))
    }

    @Test
    fun fetchModelsAndTestConnection_rejectHtmlAndHandleNestedEnvelopesAndBearerRetry() = runBlocking {
        val openAi = OpenAiAdapter()

        // 1. HTML 200 must NOT falsely report connection success when no model fallback
        server.enqueue(MockResponse().setResponseCode(200).setBody("<!doctype html><html><body>Home</body></html>"))
        val htmlTest = openAi.testConnection(server.url("/").toString(), "sk-test", model = "")
        assertFalse(htmlTest.ok)
        assertTrue(htmlTest.message.contains("HTML"))

        // 2. OpenAI 404 on /prefix/v1/models falls back to /prefix/models and parses nested {"data":{"models":[...]}}
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"not found"}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":{"models":[{"id":"deepseek-chat"},{"model":"deepseek-reasoner"}]}}"""))
        val nestedFetch = openAi.fetchModels(server.url("/custom").toString(), "sk-test")
        assertTrue(nestedFetch.isSuccess)
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), nestedFetch.getOrThrow())

        // 3. Anthropic fetchModels retries with Bearer when x-api-key gets 401
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid x-api-key"}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"claude-3-7-sonnet-20250219"}]}"""))
        val anthropic = AnthropicAdapter()
        val antRes = anthropic.fetchModels(server.url("/").toString(), "sk-relay-bearer")
        assertTrue(antRes.isSuccess)
        assertEquals(listOf("claude-3-7-sonnet-20250219"), antRes.getOrThrow())
        server.takeRequest() // html
        server.takeRequest() // 404
        server.takeRequest() // nested 200
        val req1 = server.takeRequest()
        assertEquals("sk-relay-bearer", req1.getHeader("x-api-key"))
        val req2 = server.takeRequest()
        assertEquals("Bearer sk-relay-bearer", req2.getHeader("Authorization"))
    }

    @Test
    fun streamChat_ignoresJsonNullContent_andRetriesWithoutStreamOptionsOn400() = runBlocking {
        // 1. SSE chunk with "content": null must NOT emit literal "null"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":null}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":null}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        val openAi = OpenAiAdapter()
        val events1 = openAi.streamChat(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            keyLabel = "k1",
            request = AiRequest(messages = listOf("user" to "hi"), model = "gpt-4o-mini", stream = true)
        ).toList()
        val completed1 = events1.filterIsInstance<AiStreamEvent.Completed>().single()
        assertEquals("Hello", completed1.fullText)
        server.takeRequest()

        // 2. HTTP 400 mentioning stream_options automatically retries without stream_options
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":{"message":"unknown field: stream_options"}}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Recovered\"}}]}\n\ndata: [DONE]\n\n")
        )
        val events2 = openAi.streamChat(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            keyLabel = "k1",
            request = AiRequest(messages = listOf("user" to "hi"), model = "gpt-4o-mini", stream = true)
        ).toList()
        val completed2 = events2.filterIsInstance<AiStreamEvent.Completed>().single()
        assertEquals("Recovered", completed2.fullText)

        val firstReqBody = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(firstReqBody.has("stream_options"))
        val retryReqBody = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(retryReqBody.has("stream_options"))
    }
}

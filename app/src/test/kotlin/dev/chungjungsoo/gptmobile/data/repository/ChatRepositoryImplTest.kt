package dev.chungjungsoo.gptmobile.data.repository

import android.content.ContextWrapper
import com.sun.net.httpserver.HttpServer
import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.provider.LiteRtLmAdapter
import dev.chungjungsoo.gptmobile.data.agent.tool.AgentToolResolver
import dev.chungjungsoo.gptmobile.data.agent.tool.McpClientManager
import dev.chungjungsoo.gptmobile.data.agent.tool.McpOAuthClient
import dev.chungjungsoo.gptmobile.data.agent.tool.McpOAuthCoordinator
import dev.chungjungsoo.gptmobile.data.catalog.CatalogCapabilities
import dev.chungjungsoo.gptmobile.data.catalog.CatalogEntry
import dev.chungjungsoo.gptmobile.data.context.ContextBuilder
import dev.chungjungsoo.gptmobile.data.database.dao.AgentToolBindingWithConnection
import dev.chungjungsoo.gptmobile.data.database.dao.ToolConnectionDao
import dev.chungjungsoo.gptmobile.data.database.entity.AgentToolBinding
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolConnection
import dev.chungjungsoo.gptmobile.data.database.entity.ToolConnectionAuthType
import dev.chungjungsoo.gptmobile.data.database.entity.ToolConnectionType
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEventStatus
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.dto.anthropic.request.MessageRequest
import dev.chungjungsoo.gptmobile.data.dto.anthropic.response.MessageResponseChunk
import dev.chungjungsoo.gptmobile.data.dto.google.request.GenerateContentRequest
import dev.chungjungsoo.gptmobile.data.dto.google.response.Candidate
import dev.chungjungsoo.gptmobile.data.dto.google.response.GenerateContentResponse
import dev.chungjungsoo.gptmobile.data.dto.google.response.PromptFeedback
import dev.chungjungsoo.gptmobile.data.dto.groq.request.GroqChatCompletionRequest
import dev.chungjungsoo.gptmobile.data.dto.groq.response.GroqChatCompletionChunk
import dev.chungjungsoo.gptmobile.data.dto.groq.response.GroqChoice
import dev.chungjungsoo.gptmobile.data.dto.groq.response.GroqDelta
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ChatCompletionRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ChatCompletionChunk
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ChatFunctionDelta
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ChatToolCallDelta
import dev.chungjungsoo.gptmobile.data.dto.openai.response.Choice
import dev.chungjungsoo.gptmobile.data.dto.openai.response.Delta
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputTextDeltaEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.localruntime.FakeLocalRuntime
import dev.chungjungsoo.gptmobile.data.localruntime.LocalRuntime
import dev.chungjungsoo.gptmobile.data.localruntime.LocalRuntimeEvent
import dev.chungjungsoo.gptmobile.data.localruntime.ScriptedToolInvocation
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.model.GeminiSafetySettings
import dev.chungjungsoo.gptmobile.data.network.AnthropicAPI
import dev.chungjungsoo.gptmobile.data.network.GoogleAPI
import dev.chungjungsoo.gptmobile.data.network.GroqAPI
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPIImpl
import dev.chungjungsoo.gptmobile.data.network.ProviderRequestConfig
import dev.chungjungsoo.gptmobile.data.network.UploadedProviderFile
import dev.chungjungsoo.gptmobile.data.security.SecretVault
import dev.chungjungsoo.gptmobile.util.AttachmentPayloadCache
import dev.chungjungsoo.gptmobile.util.FileUtils
import io.ktor.client.engine.cio.CIO
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRepositoryImplTest {

    @Test(expected = IllegalStateException::class)
    fun `blank response input without encodable parts throws`() {
        validateResponseInputPartsOrThrow("", 0, 42)
    }

    @Test
    fun `response input with text does not throw when image encoding fails`() {
        validateResponseInputPartsOrThrow("hello", 0, 42)
    }

    @Test
    fun `response input with encoded image parts does not throw when text is blank`() {
        validateResponseInputPartsOrThrow("", 1, 42)
    }

    @Test
    fun `complete chat emits loading before request preparation`() = runBlocking {
        val repository = createRepository()
        val firstState = withTimeout(100) {
            repository.completeChat(
                userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
                assistantMessages = emptyList(),
                platform = customPlatform(),
                runId = "test-run"
            ).first()
        }

        assertEquals(ApiState.Loading, firstState)
    }

    @Test
    fun `groq path uses groq api and emits parsed reasoning`() = runBlocking {
        val groqAPI = FakeGroqAPI(
            flowOf(
                GroqChatCompletionChunk(
                    choices = listOf(
                        GroqChoice(
                            index = 0,
                            delta = GroqDelta(
                                reasoning = "Plan",
                                content = "Answer"
                            )
                        )
                    )
                )
            )
        )
        val openAIAPI = RecordingOpenAIAPI()
        val repository = createRepository(
            groqAPI = groqAPI,
            openAIAPI = openAIAPI
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = groqPlatform(reasoning = true, model = "qwen/qwen3-32b"),
            runId = "test-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Thinking("Plan"),
                ApiState.Success("Answer"),
                ApiState.Done
            ),
            states
        )
        assertEquals(1, groqAPI.streamCalls)
        assertEquals(0, openAIAPI.streamChatCompletionCalls)
        assertEquals(8_192, groqAPI.lastRequest?.maxCompletionTokens)
    }

    @Test
    fun `litert lm path uses local runtime and streams thinking and text`() = runBlocking {
        val runtime = FakeLocalRuntime().apply {
            scriptedEvents = listOf(
                listOf(
                    LocalRuntimeEvent.ThinkingDelta("plan"),
                    LocalRuntimeEvent.TextDelta("hello"),
                    LocalRuntimeEvent.Done
                )
            )
        }
        val repository = createRepository(
            localRuntime = runtime,
            localModelRepository = FakeLocalModelRepository(
                downloadedPaths = mapOf("gemma3-1b-it" to "/models/gemma.litertlm")
            )
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = localPlatform(),
            runId = "local-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Notice(LiteRtLmAdapter.DEFAULT_LOADING_MODEL),
                ApiState.Thinking("plan"),
                ApiState.Success("hello"),
                ApiState.Done
            ),
            states
        )
        assertEquals(listOf("Hi"), runtime.sendMessageCalls)
        assertEquals(1, runtime.loadEngineCalls.size)
    }

    @Test
    fun `litert lm tool capable run records engine owned tool calls on the timeline`() = runBlocking {
        val runtime = FakeLocalRuntime().apply {
            scriptedEvents = listOf(
                listOf(
                    LocalRuntimeEvent.TextDelta("before"),
                    LocalRuntimeEvent.TextDelta("after"),
                    LocalRuntimeEvent.Done
                )
            )
            scriptedToolInvocations = listOf(
                listOf(ScriptedToolInvocation("current_date", "{}"))
            )
        }
        val traceDao = RecordingToolEventDao()
        val repository = createRepository(
            localRuntime = runtime,
            agentToolResolver = toolResolver(
                SingleToolConnectionDao(binding = AgentToolBinding("binding-date", "local-platform", null, "current_date")),
                MapSecretVault(emptyMap())
            ),
            localModelRepository = FakeLocalModelRepository(
                downloadedPaths = mapOf("gemma3-1b-it" to "/models/gemma.litertlm")
            ),
            modelCatalogRepository = FakeModelCatalogRepository(
                listOf(CatalogEntry(id = "gemma3-1b-it", capabilities = CatalogCapabilities(tools = true)))
            ),
            toolEventRecorder = ToolEventRecorder(traceDao.asDao())
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = localPlatform(),
            runId = "run-local-tool"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Notice(LiteRtLmAdapter.DEFAULT_LOADING_MODEL),
                ApiState.Success("before"),
                ApiState.ToolCall(toolSequence = 0),
                ApiState.Success("after"),
                ApiState.Done
            ),
            states
        )
        assertEquals(1, runtime.sendMessageCalls.size)
        assertEquals(listOf("current_date"), runtime.createConversationCalls.single().tools.map { it.name })
        assertTrue(runtime.createConversationCalls.single().isConstrainedDecodingEnabled)
        val event = traceDao.events.single()
        assertEquals("run-local-tool", event.runId)
        assertEquals("current_date", event.toolName)
        assertEquals(ToolEventStatus.COMPLETED, event.status)
        assertFalse(event.isError)
    }

    @Test
    fun `groq token limit reports failure instead of completing with only thinking`() = runBlocking {
        val groqAPI = FakeGroqAPI(
            flowOf(
                GroqChatCompletionChunk(
                    choices = listOf(
                        GroqChoice(
                            index = 0,
                            delta = GroqDelta(reasoning = "Still reasoning"),
                            finishReason = "length"
                        )
                    )
                )
            )
        )
        val repository = createRepository(groqAPI = groqAPI)

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = groqPlatform(reasoning = true, model = "qwen/qwen3.6-27b"),
            runId = "test-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Thinking("Still reasoning"),
                ApiState.Error("Groq reached the model output limit before producing a final answer."),
                ApiState.Done
            ),
            states
        )
    }

    @Test
    fun `groq raw think fallback populates thinking state`() = runBlocking {
        val groqAPI = FakeGroqAPI(
            flowOf(
                GroqChatCompletionChunk(
                    choices = listOf(
                        GroqChoice(
                            index = 0,
                            delta = GroqDelta(content = "<think>Secret</think>\nVisible")
                        )
                    )
                )
            )
        )
        val repository = createRepository(groqAPI = groqAPI)

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = groqPlatform(reasoning = true, model = "qwen/qwen3-32b"),
            runId = "test-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Thinking("Secret"),
                ApiState.Success("Visible"),
                ApiState.Done
            ),
            states
        )
    }

    @Test
    fun `groq reasoning disabled hides qwen reasoning`() = runBlocking {
        val groqAPI = FakeGroqAPI(emptyFlow())
        val repository = createRepository(groqAPI = groqAPI)

        repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = groqPlatform(reasoning = false, model = "qwen/qwen3-32b"),
            runId = "test-run"
        ).toList()

        val request = groqAPI.lastRequest
        assertEquals("hidden", request?.reasoningFormat)
        assertNull(request?.includeReasoning)
        assertNull(request?.reasoningEffort)
    }

    @Test
    fun `groq reasoning disabled turns off gpt oss reasoning`() = runBlocking {
        val groqAPI = FakeGroqAPI(emptyFlow())
        val repository = createRepository(groqAPI = groqAPI)

        repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = groqPlatform(reasoning = false, model = "openai/gpt-oss-20b"),
            runId = "test-run"
        ).toList()

        val request = groqAPI.lastRequest
        assertNull(request?.reasoningFormat)
        assertEquals(false, request?.includeReasoning)
        assertNull(request?.reasoningEffort)
    }

    @Test
    fun `google request includes configured safety settings`() = runBlocking {
        val googleAPI = FakeGoogleAPI()
        val repository = createRepository(googleAPI = googleAPI)

        repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = googlePlatform(),
            runId = "test-run"
        ).toList()

        assertEquals(1, googleAPI.streamCalls)
        assertEquals(
            listOf(
                GeminiSafetySettings.HARM_CATEGORY_HARASSMENT to GeminiSafetySettings.BLOCK_LOW_AND_ABOVE,
                GeminiSafetySettings.HARM_CATEGORY_HATE_SPEECH to GeminiSafetySettings.BLOCK_MEDIUM_AND_ABOVE,
                GeminiSafetySettings.HARM_CATEGORY_SEXUALLY_EXPLICIT to GeminiSafetySettings.BLOCK_ONLY_HIGH,
                GeminiSafetySettings.HARM_CATEGORY_DANGEROUS_CONTENT to GeminiSafetySettings.BLOCK_NONE
            ),
            googleAPI.lastRequest?.safetySettings?.map { it.category to it.threshold }
        )
    }

    @Test
    fun `google prompt safety block emits error`() = runBlocking {
        val repository = createRepository(
            googleAPI = FakeGoogleAPI(
                flowOf(
                    GenerateContentResponse(
                        promptFeedback = PromptFeedback(blockReason = "SAFETY")
                    )
                )
            )
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = googlePlatform(),
            runId = "test-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Error("Gemini safety settings blocked the prompt: SAFETY"),
                ApiState.Done
            ),
            states
        )
    }

    @Test
    fun `google safety finish reason emits error`() = runBlocking {
        val repository = createRepository(
            googleAPI = FakeGoogleAPI(
                flowOf(
                    GenerateContentResponse(
                        candidates = listOf(Candidate(finishReason = "SAFETY"))
                    )
                )
            )
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Hi", platformType = null)),
            assistantMessages = emptyList(),
            platform = googlePlatform(),
            runId = "test-run"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Error("Gemini safety settings blocked the response."),
                ApiState.Done
            ),
            states
        )
    }

    @Test
    fun `failed historical turn is excluded from subsequent inline budget checks`() = runBlocking {
        val openAIAPI = RecordingOpenAIAPI()
        val repository = createRepository(openAIAPI = openAIAPI)
        val tempDir = kotlin.io.path.createTempDirectory("context-inline-budget").toFile().apply {
            deleteOnExit()
        }
        val missingAttachmentFile = File(tempDir, "oversized-${UUID.randomUUID()}.png")
        if (missingAttachmentFile.exists()) {
            missingAttachmentFile.delete()
        }
        assertFalse(missingAttachmentFile.exists())
        val failedTurnAttachment = ChatAttachment(
            localFilePath = missingAttachmentFile.absolutePath,
            preparedFilePath = missingAttachmentFile.absolutePath,
            displayName = "oversized.png",
            mimeType = "image/png",
            sizeBytes = 13L * 1024 * 1024
        )
        val customPlatform = customPlatform()

        val states = repository.completeChat(
            userMessages = listOf(
                MessageV2(
                    id = 1,
                    content = "",
                    platformType = null,
                    attachments = listOf(failedTurnAttachment)
                ),
                MessageV2(
                    id = 2,
                    content = "Try again with text only",
                    platformType = null
                )
            ),
            assistantMessages = listOf(
                listOf(
                    MessageV2(
                        id = 11,
                        content = "Error: These images are too large to upload safely on this provider.",
                        platformType = customPlatform.uid
                    )
                ),
                listOf(
                    MessageV2(
                        id = 12,
                        content = "",
                        platformType = customPlatform.uid
                    )
                )
            ),
            platform = customPlatform,
            runId = "test-run"
        ).toList()

        assertEquals(listOf(ApiState.Loading, ApiState.Done), states)
        assertEquals(1, openAIAPI.streamChatCompletionCalls)
    }

    @Test
    fun `complete chat executes assigned web search and persists its trace`() = runBlocking {
        val connection = ToolConnection(
            connectionUid = "search-1",
            name = "Fixture search",
            alias = "fixture_search",
            type = ToolConnectionType.FIRECRAWL,
            endpointUrl = "https://api.firecrawl.dev/v2/search",
            authType = ToolConnectionAuthType.BEARER,
            secretRef = null,
            oauthClientId = null
        )
        val toolDao = SingleToolConnectionDao(
            connection,
            AgentToolBinding(
                bindingUid = "binding-1",
                profileUid = "custom-platform",
                connectionUid = connection.connectionUid,
                toolName = "web_search"
            )
        )
        val vault = MapSecretVault(emptyMap())
        val traceDao = RecordingToolEventDao()
        val openAIAPI = RecordingOpenAIAPI(
            ArrayDeque(
                listOf(
                    flowOf(
                        ChatCompletionChunk(
                            choices = listOf(
                                Choice(
                                    index = 0,
                                    delta = Delta(
                                        content = "before",
                                        toolCalls = listOf(
                                            ChatToolCallDelta(
                                                index = 0,
                                                id = "call_exact",
                                                function = ChatFunctionDelta("web_search", "{\"query\":\"fixture\"}")
                                            )
                                        )
                                    ),
                                    finishReason = "tool_calls"
                                )
                            )
                        )
                    ),
                    flowOf(ChatCompletionChunk(choices = listOf(Choice(0, Delta(content = "after"), finishReason = "stop"))))
                )
            )
        )
        val repository = createRepository(
            openAIAPI = openAIAPI,
            agentToolResolver = toolResolver(toolDao, vault),
            toolEventRecorder = ToolEventRecorder(traceDao.asDao())
        )

        val states = repository.completeChat(
            userMessages = listOf(MessageV2(content = "Search", platformType = null)),
            assistantMessages = emptyList(),
            platform = customPlatform(),
            runId = "run-web"
        ).toList()

        assertEquals(
            listOf(
                ApiState.Loading,
                ApiState.Success("before"),
                ApiState.ToolCall(toolSequence = 0),
                ApiState.Success("after"),
                ApiState.Done
            ),
            states
        )
        assertEquals(listOf("web_search"), openAIAPI.requests.first().tools!!.map { it.function.name }.sorted())
        assertEquals("call_exact", openAIAPI.requests.last().messages.takeLast(2).first().toolCalls!!.single().id)
        val event = traceDao.events.single()
        assertEquals("run-web", event.runId)
        assertEquals("call_exact", event.callId)
        assertEquals("Fixture search", event.connectionNameSnapshot)
        assertEquals(ToolEventStatus.FAILED, event.status)
        assertTrue(event.result.orEmpty().contains("missing credential"))
    }

    @Test
    fun `mid reply compaction continues completed tool work without replaying the request`() = runBlocking {
        val requests = mutableListOf<ChatCompletionRequest>()
        var normalRounds = 0
        val api = object : OpenAIAPI by RecordingOpenAIAPI() {
            override fun streamChatCompletion(request: ChatCompletionRequest, timeoutSeconds: Int, config: ProviderRequestConfig): Flow<ChatCompletionChunk> {
                requests += request
                val delta = if (request.tools.isNullOrEmpty()) {
                    Delta(content = "current_date completed successfully. Continue the outstanding reply with this result.")
                } else if (++normalRounds == 1) {
                    Delta(
                        content = "before " + "x".repeat(5000),
                        toolCalls = listOf(ChatToolCallDelta(0, "call_once", function = ChatFunctionDelta("current_date", "{}")))
                    )
                } else {
                    Delta(content = "Finished with the date.")
                }
                return flowOf(ChatCompletionChunk(choices = listOf(Choice(0, delta, finishReason = if (delta.toolCalls.isNullOrEmpty()) "stop" else "tool_calls"))))
            }
        }
        val trace = RecordingToolEventDao()
        val store = dev.chungjungsoo.gptmobile.data.context.InMemoryCompactionStore()
        val repository = createRepository(
            openAIAPI = api,
            agentToolResolver = toolResolver(
                SingleToolConnectionDao(binding = AgentToolBinding("binding-mid-run", "custom-platform", null, "current_date")),
                MapSecretVault(emptyMap())
            ),
            toolEventRecorder = ToolEventRecorder(trace.asDao()),
            contextLimit = 1000,
            compactionStore = store
        )
        val states = repository.completeChat(
            listOf(MessageV2(chatId = 60, content = "CALL-ONCE: get the current date", platformType = null)),
            emptyList(),
            customPlatform().copy(maxTokens = 128),
            "mid-run"
        ).toList()
        assertFalse(states.toString(), states.any { it is ApiState.Error })
        assertEquals(2, normalRounds)
        assertEquals(1, trace.events.size)
        val continuation = NetworkClient.openAIJson.encodeToString(ChatCompletionRequest.serializer(), requests.last())
        assertTrue(continuation, continuation.contains("current_date completed"))
        assertFalse(continuation.contains("CALL-ONCE"))
        assertEquals(null, store.getCheckpoint(60, "custom-platform"))
        assertTrue(states.contains(ApiState.Compaction(true)))
    }

    @Test
    fun `nvidia image request uses chat completions and does not call the files api`() = runBlocking {
        val image = tempImage()
        AttachmentPayloadCache.put(image.absolutePath, FileUtils.EncodedImage("image/png", "aGVsbG8="))
        try {
            withGateway { apiUrl, requests, api ->
                val states = createRepository(openAIAPI = api).completeChat(
                    userMessages = listOf(imageMessage(image, "What is in this image?")),
                    assistantMessages = emptyList(),
                    platform = nvidiaPlatform(apiUrl),
                    runId = "nvidia-image"
                ).toList()

                assertTrue(states.toString(), states.none { it is ApiState.Error })
                assertTrue(requests.none { it.path.contains("/files") })
                val generation = requests.single { it.path.endsWith("/chat/completions") }
                val json = NetworkClient.openAIJson.parseToJsonElement(generation.body).jsonObject
                assertEquals("nvidia/nemotron-3.5-super-vl-120b-a12b", json.getValue("model").jsonPrimitive.content)
                val messages = json.getValue("messages").jsonArray
                val system = messages.first { it.jsonObject.getValue("role").jsonPrimitive.content == "system" }.jsonObject
                assertEquals("Your task is to answer my questions precisely.", system.getValue("content").jsonPrimitive.content)
                val imagePart = messages
                    .first { it.jsonObject.getValue("role").jsonPrimitive.content == "user" }
                    .jsonObject
                    .getValue("content")
                    .jsonArray
                    .map { it.jsonObject }
                    .single { it.getValue("type").jsonPrimitive.content == "image_url" }
                assertEquals(
                    "data:image/png;base64,aGVsbG8=",
                    imagePart.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content
                )
                assertTrue(states.contains(ApiState.Success("a sign")))
            }
        } finally {
            AttachmentPayloadCache.remove(image.absolutePath)
            image.delete()
        }
    }

    @Test
    fun `nvidia text request stays on the responses endpoint`() = runBlocking {
        withGateway { apiUrl, requests, api ->
            val states = createRepository(openAIAPI = api).completeChat(
                userMessages = listOf(MessageV2(content = "Hello", platformType = null)),
                assistantMessages = emptyList(),
                platform = nvidiaPlatform(apiUrl),
                runId = "nvidia-text"
            ).toList()

            assertTrue(states.toString(), states.none { it is ApiState.Error })
            assertTrue(requests.none { it.path.contains("/files") || it.path.endsWith("/chat/completions") })
            val generation = requests.single { it.path.endsWith("/responses") }
            assertTrue(generation.body.contains("\"content\":\"Hello\""))
            assertTrue(states.contains(ApiState.Success("ok")))
        }
    }

    @Test
    fun `nvidia text follow-up after an image turn stays on chat completions`() = runBlocking {
        val image = tempImage()
        AttachmentPayloadCache.put(image.absolutePath, FileUtils.EncodedImage("image/png", "aGVsbG8="))
        try {
            withGateway { apiUrl, requests, api ->
                val states = createRepository(openAIAPI = api).completeChat(
                    userMessages = listOf(
                        imageMessage(image, "What is in this image?"),
                        MessageV2(content = "What colour is it?", platformType = null)
                    ),
                    assistantMessages = listOf(
                        listOf(MessageV2(content = "A sign.", platformType = "nvidia")),
                        emptyList()
                    ),
                    platform = nvidiaPlatform(apiUrl),
                    runId = "nvidia-follow-up"
                ).toList()

                assertTrue(states.toString(), states.none { it is ApiState.Error })
                assertEquals(listOf("/v1/chat/completions"), requests.map { it.path })
                val messages = NetworkClient.openAIJson.parseToJsonElement(requests.single().body)
                    .jsonObject
                    .getValue("messages")
                    .jsonArray
                    .map { it.jsonObject }
                assertEquals(
                    listOf("system", "user", "assistant", "user"),
                    messages.map { it.getValue("role").jsonPrimitive.content }
                )
                assertTrue(messages[0].getValue("content").jsonPrimitive.isString)
                assertEquals(
                    listOf("text", "image_url"),
                    messages[1].getValue("content").jsonArray.map { it.jsonObject.getValue("type").jsonPrimitive.content }
                )
                assertEquals("A sign.", messages[2].getValue("content").jsonPrimitive.content)
                assertEquals("What colour is it?", messages[3].getValue("content").jsonPrimitive.content)
            }
        } finally {
            AttachmentPayloadCache.remove(image.absolutePath)
            image.delete()
        }
    }

    @Test
    fun `official openai image request still uploads a file and uses responses`() = runBlocking {
        val openAIAPI = RecordingOpenAIAPI(
            responseRounds = ArrayDeque(
                listOf(flowOf(OutputTextDeltaEvent("item_1", 0, 0, "caption")))
            )
        )
        val image = ChatAttachment(
            localFilePath = "/tmp/official.png",
            preparedFilePath = "/tmp/official.png",
            displayName = "official.png",
            mimeType = "image/png",
            sizeBytes = 4
        )

        val states = createRepository(openAIAPI = openAIAPI).completeChat(
            userMessages = listOf(
                MessageV2(content = "Describe this", platformType = null, attachments = listOf(image))
            ),
            assistantMessages = emptyList(),
            platform = PlatformV2(
                uid = "openai",
                name = "OpenAI",
                compatibleType = ClientType.OPENAI,
                apiUrl = ModelConstants.OPENAI_API_URL,
                model = "gpt-5.6"
            ),
            runId = "openai-image"
        ).toList()

        assertTrue(states.toString(), states.none { it is ApiState.Error })
        assertEquals(1, openAIAPI.uploadCount)
        assertEquals(1, openAIAPI.streamResponsesCalls)
        assertEquals(0, openAIAPI.streamChatCompletionCalls)
        val encoded = NetworkClient.openAIJson.encodeToString(openAIAPI.responseRequests.single())
        assertTrue(encoded.contains("\"file_id\":\"file-uploaded\""))
        assertTrue(states.contains(ApiState.Success("caption")))
    }

    @Test
    fun `draft check does not wait on an MCP server that never answers`() = runTest {
        val release = CountDownLatch(1)
        val handlerThreads = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = handlerThreads
        server.createContext("/") { exchange ->
            release.await(30, TimeUnit.SECONDS)
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        try {
            val platform = customPlatform()
            val connection = ToolConnection(
                connectionUid = "mcp-silent",
                name = "Silent",
                alias = "silent",
                type = ToolConnectionType.MCP,
                endpointUrl = "http://127.0.0.1:${server.address.port}/mcp",
                authType = ToolConnectionAuthType.NONE,
                secretRef = null,
                oauthClientId = null,
                allowCleartext = true
            )
            val binding = AgentToolBinding(
                bindingUid = "silent-echo",
                profileUid = platform.uid,
                connectionUid = connection.connectionUid,
                toolName = "echo"
            )
            val repository = createRepository(
                agentToolResolver = toolResolver(SingleToolConnectionDao(connection, binding), MapSecretVault(emptyMap()))
            )

            val issue = repository.validateDraftCapacity(platform, MessageV2(content = "hello", platformType = null))

            assertNull(issue)
            assertTrue("validation waited ${testScheduler.currentTime}ms of virtual time", testScheduler.currentTime in 1..10_000)
        } finally {
            release.countDown()
            server.stop(0)
            handlerThreads.shutdownNow()
        }
    }

    @Test
    fun `draft checks sharing a silent MCP server both finish when the first one times out`() = runTest {
        val release = CountDownLatch(1)
        val handlerThreads = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = handlerThreads
        server.createContext("/") { exchange ->
            release.await(30, TimeUnit.SECONDS)
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        try {
            val first = customPlatform()
            val second = customPlatform().copy(uid = "custom-platform-2")
            val connection = ToolConnection(
                connectionUid = "mcp-shared",
                name = "Shared",
                alias = "shared",
                type = ToolConnectionType.MCP,
                endpointUrl = "http://127.0.0.1:${server.address.port}/mcp",
                authType = ToolConnectionAuthType.NONE,
                secretRef = null,
                oauthClientId = null,
                allowCleartext = true
            )
            val bindings = listOf(first, second).map { platform ->
                AgentToolBinding(bindingUid = "${platform.uid}-echo", profileUid = platform.uid, connectionUid = connection.connectionUid, toolName = "echo")
            }
            val repository = createRepository(
                agentToolResolver = toolResolver(SingleToolConnectionDao(connection, bindings.first(), bindings.drop(1)), MapSecretVault(emptyMap()))
            )
            val message = MessageV2(content = "hello", platformType = null)

            // The second check joins the first one's connect. The first times out at 5 s and cancels
            // that connect; the second must treat it as an unavailable tool list, not as its own stop.
            val issues = coroutineScope {
                val firstCheck = async { repository.validateDraftCapacity(first, message) }
                val secondCheck = async {
                    delay(1_000)
                    repository.validateDraftCapacity(second, message)
                }
                listOf(firstCheck.await(), secondCheck.await())
            }

            assertEquals(listOf(null, null), issues)
        } finally {
            release.countDown()
            server.stop(0)
            handlerThreads.shutdownNow()
        }
    }

    private fun createRepository(
        groqAPI: GroqAPI = FakeGroqAPI(emptyFlow()),
        openAIAPI: OpenAIAPI = RecordingOpenAIAPI(),
        googleAPI: GoogleAPI = FakeGoogleAPI(),
        agentToolResolver: AgentToolResolver = emptyToolResolver(),
        toolEventRecorder: ToolEventRecorder = ToolEventRecorder(proxy()),
        localRuntime: LocalRuntime = FakeLocalRuntime(),
        localModelRepository: LocalModelRepository = FakeLocalModelRepository(),
        modelCatalogRepository: ModelCatalogRepository = FakeModelCatalogRepository(),
        contextLimit: Int = 128_000,
        compactionStore: dev.chungjungsoo.gptmobile.data.context.CompactionStore = dev.chungjungsoo.gptmobile.data.context.InMemoryCompactionStore()
    ): ChatRepositoryImpl = ChatRepositoryImpl(
        context = ContextWrapper(null),
        chatRoomDao = proxy(),
        messageDao = proxy(),
        chatRoomV2Dao = proxy(),
        messageV2Dao = proxy(),
        chatPlatformModelV2Dao = proxy(),
        agentPersistenceDao = proxy(),
        agentRunDao = proxy(),
        settingRepository = proxy(),
        openAIAPI = openAIAPI,
        groqAPI = groqAPI,
        anthropicAPI = FakeAnthropicAPI(),
        googleAPI = googleAPI,
        attachmentUploadCoordinator = AttachmentUploadCoordinator(
            openAIAPI,
            FakeAnthropicAPI(),
            googleAPI
        ),
        contextBuilder = ContextBuilder(),
        agentToolResolver = agentToolResolver,
        toolEventRecorder = toolEventRecorder,
        localRuntime = localRuntime,
        localModelRepository = localModelRepository,
        modelCatalogRepository = modelCatalogRepository,
        deviceSocModel = "",
        compactionStore = compactionStore,
        remoteContextWindowLookup = dev.chungjungsoo.gptmobile.data.context.RemoteContextWindowLookup { platform ->
            if (platform.compatibleType == dev.chungjungsoo.gptmobile.data.model.ClientType.LITERT_LM) null else contextLimit
        }
    )

    private fun emptyToolResolver(): AgentToolResolver {
        val vault = MapSecretVault(emptyMap())
        return toolResolver(SingleToolConnectionDao(), vault)
    }

    private fun toolResolver(toolDao: ToolConnectionDao, vault: SecretVault): AgentToolResolver {
        val repository = ToolConnectionRepository(toolDao, vault)
        val networkClient = NetworkClient(CIO)
        val manager = McpClientManager(networkClient())
        return AgentToolResolver(
            repository,
            vault,
            networkClient,
            manager,
            McpOAuthCoordinator(McpOAuthClient(networkClient()), repository, vault, manager)
        )
    }

    private fun groqPlatform(reasoning: Boolean, model: String) = PlatformV2(
        uid = "groq-platform",
        name = "Groq",
        compatibleType = ClientType.GROQ,
        apiUrl = "https://api.groq.com/openai/",
        model = model,
        reasoning = reasoning
    )

    private fun googlePlatform() = PlatformV2(
        uid = "google-platform",
        name = "Google",
        compatibleType = ClientType.GOOGLE,
        apiUrl = "https://generativelanguage.googleapis.com",
        model = "gemini-3-pro-preview",
        harassmentSafetyThreshold = GeminiSafetySettings.BLOCK_LOW_AND_ABOVE,
        hateSpeechSafetyThreshold = GeminiSafetySettings.BLOCK_MEDIUM_AND_ABOVE,
        sexuallyExplicitSafetyThreshold = GeminiSafetySettings.BLOCK_ONLY_HIGH,
        dangerousContentSafetyThreshold = GeminiSafetySettings.BLOCK_NONE
    )

    private fun localPlatform() = PlatformV2(
        uid = "local-platform",
        name = "Local",
        compatibleType = ClientType.LITERT_LM,
        apiUrl = "",
        model = "gemma3-1b-it",
        temperature = 1.0f,
        topP = 0.95f,
        topK = 40,
        maxTokens = 1024,
        accelerator = "gpu"
    )

    private fun tempImage(): File = File.createTempFile("nemotron", ".png").apply {
        writeBytes(byteArrayOf(1, 2, 3, 4))
        deleteOnExit()
    }

    private fun imageMessage(image: File, text: String) = MessageV2(
        content = text,
        platformType = null,
        attachments = listOf(
            ChatAttachment(
                localFilePath = image.absolutePath,
                preparedFilePath = image.absolutePath,
                displayName = "photo.png",
                mimeType = "image/png",
                sizeBytes = image.length()
            )
        )
    )

    private fun nvidiaPlatform(apiUrl: String) = PlatformV2(
        uid = "nvidia",
        name = "NVIDIA",
        compatibleType = ClientType.OPENAI,
        apiUrl = apiUrl,
        token = "test-key",
        model = "nvidia/nemotron-3.5-super-vl-120b-a12b",
        systemPrompt = "Your task is to answer my questions precisely."
    )

    private suspend fun withGateway(
        block: suspend (apiUrl: String, requests: List<CapturedRequest>, api: OpenAIAPI) -> Unit
    ) {
        val requests = java.util.concurrent.CopyOnWriteArrayList<CapturedRequest>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.use { String(it.readBytes(), Charsets.UTF_8) }
            val path = exchange.requestURI.path
            requests.add(CapturedRequest(path, body))
            val generation = path.endsWith("/chat/completions") || path.endsWith("/responses")
            val response = when {
                path.endsWith("/chat/completions") ->
                    "data: {\"id\":\"chat_1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"a sign\"}}]}\n\ndata: [DONE]\n\n"

                path.endsWith("/responses") ->
                    "data: {\"type\":\"response.output_text.delta\",\"item_id\":\"item_1\",\"output_index\":0,\"content_index\":0,\"delta\":\"ok\"}\n\n"

                else -> "404 page not found"
            }
            val bytes = response.toByteArray()
            exchange.responseHeaders.set("Content-Type", if (generation) "text/event-stream" else "text/plain")
            exchange.sendResponseHeaders(if (generation) 200 else 404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val network = NetworkClient(CIO)
        try {
            block("http://127.0.0.1:${server.address.port}/v1/", requests, OpenAIAPIImpl(network))
        } finally {
            network().close()
            server.stop(0)
        }
    }

    private data class CapturedRequest(val path: String, val body: String)

    private fun customPlatform() = PlatformV2(
        uid = "custom-platform",
        name = "Custom",
        compatibleType = ClientType.CUSTOM,
        apiUrl = "https://example.com",
        model = "custom-model",
        stream = true
    )

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> proxy(): T {
        val handler = InvocationHandler { _, method, _ ->
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                Unit::class.java -> Unit
                else -> null
            }
        }

        return Proxy.newProxyInstance(
            T::class.java.classLoader,
            arrayOf(T::class.java),
            handler
        ) as T
    }

    private class FakeGroqAPI(
        private val chunks: Flow<GroqChatCompletionChunk>
    ) : GroqAPI {
        var streamCalls = 0
        var lastRequest: GroqChatCompletionRequest? = null

        override fun streamChatCompletion(
            request: GroqChatCompletionRequest,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ): Flow<GroqChatCompletionChunk> {
            streamCalls += 1
            lastRequest = request
            return chunks
        }
    }

    private class RecordingOpenAIAPI(
        private val chatRounds: ArrayDeque<Flow<ChatCompletionChunk>> = ArrayDeque(),
        private val responseRounds: ArrayDeque<Flow<ResponsesStreamEvent>> = ArrayDeque()
    ) : OpenAIAPI {
        var streamChatCompletionCalls = 0
        var streamResponsesCalls = 0
        var uploadCount = 0
        val requests = mutableListOf<ChatCompletionRequest>()
        val responseRequests = mutableListOf<ResponsesRequest>()

        override fun streamChatCompletion(
            request: ChatCompletionRequest,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ): Flow<ChatCompletionChunk> {
            streamChatCompletionCalls += 1
            requests += request
            return chatRounds.removeFirstOrNull() ?: emptyFlow()
        }

        override fun streamResponses(
            request: ResponsesRequest,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ): Flow<ResponsesStreamEvent> {
            streamResponsesCalls += 1
            responseRequests += request
            return responseRounds.removeFirstOrNull() ?: emptyFlow()
        }

        override suspend fun uploadFile(
            filePath: String,
            fileName: String,
            mimeType: String,
            config: ProviderRequestConfig
        ): UploadedProviderFile {
            uploadCount += 1
            return UploadedProviderFile(id = "file-uploaded", mimeType = mimeType)
        }

        override suspend fun isFileAvailable(fileId: String, config: ProviderRequestConfig): Boolean = false

        override suspend fun compactResponses(
            request: dev.chungjungsoo.gptmobile.data.dto.openai.request.CompactResponsesRequest,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ) = dev.chungjungsoo.gptmobile.data.dto.openai.request.CompactResponsesResult()
    }

    private class FakeAnthropicAPI : AnthropicAPI {
        override fun streamChatMessage(
            messageRequest: MessageRequest,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ): Flow<MessageResponseChunk> = emptyFlow()

        override suspend fun uploadFile(
            filePath: String,
            fileName: String,
            mimeType: String,
            config: ProviderRequestConfig
        ): UploadedProviderFile = UploadedProviderFile(id = "anthropic-file", mimeType = mimeType)

        override suspend fun isFileAvailable(fileId: String, config: ProviderRequestConfig): Boolean = false
    }

    private class FakeGoogleAPI(
        private val chunks: Flow<GenerateContentResponse> = emptyFlow()
    ) : GoogleAPI {
        var streamCalls = 0
        var lastRequest: GenerateContentRequest? = null

        override fun streamGenerateContent(
            request: GenerateContentRequest,
            model: String,
            timeoutSeconds: Int,
            config: ProviderRequestConfig
        ): Flow<GenerateContentResponse> {
            streamCalls += 1
            lastRequest = request
            return chunks
        }

        override suspend fun uploadFile(
            filePath: String,
            fileName: String,
            mimeType: String,
            config: ProviderRequestConfig
        ): UploadedProviderFile = UploadedProviderFile(id = "google-file", mimeType = mimeType)

        override suspend fun isFileAvailable(fileName: String, config: ProviderRequestConfig): Boolean = false
    }
}

private class MapSecretVault(
    private val values: Map<String, ByteArray>
) : SecretVault {
    override suspend fun put(secretRef: String, secret: ByteArray) = Unit

    override suspend fun read(secretRef: String): ByteArray? = values[secretRef]?.copyOf()

    override suspend fun delete(secretRef: String) = Unit
}

private class SingleToolConnectionDao(
    connection: ToolConnection? = null,
    binding: AgentToolBinding? = null,
    moreBindings: List<AgentToolBinding> = emptyList()
) : ToolConnectionDao {
    private val connections = listOfNotNull(connection)
    private val bindings = listOfNotNull(binding) + moreBindings

    override suspend fun listConnections(): List<ToolConnection> = connections

    override suspend fun getConnection(connectionUid: String): ToolConnection? = connections.firstOrNull { it.connectionUid == connectionUid }

    override suspend fun getConnectionsByUids(connectionUids: List<String>): List<ToolConnection> = connections.filter { it.connectionUid in connectionUids }

    override suspend fun upsertConnection(connection: ToolConnection) = Unit

    override suspend fun deleteConnectionByUid(connectionUid: String) = Unit

    override suspend fun listBindingsByProfile(profileUid: String): List<AgentToolBinding> = bindings.filter { it.profileUid == profileUid }

    override suspend fun insertBinding(binding: AgentToolBinding) = Unit

    override suspend fun deleteConnectionToolBindingsForTypes(profileUid: String, toolName: String, connectionTypes: List<String>) = Unit

    override suspend fun deleteBuiltInToolBinding(profileUid: String, toolName: String) = Unit

    override suspend fun deleteConnectionBindingsForType(profileUid: String, connectionType: String) = Unit

    override suspend fun listBindingsWithConnections(profileUid: String): List<AgentToolBindingWithConnection> = listBindingsByProfile(profileUid).map { row ->
        AgentToolBindingWithConnection(row, row.connectionUid?.let { uid -> connections.firstOrNull { it.connectionUid == uid } })
    }
}

private class RecordingToolEventDao {
    val events = mutableListOf<ToolEvent>()

    @Suppress("UNCHECKED_CAST")
    fun asDao(): dev.chungjungsoo.gptmobile.data.database.dao.AgentPersistenceDao {
        val handler = InvocationHandler { _, method, args ->
            when (method.name) {
                "insertToolEvent" -> {
                    events += args!![0] as ToolEvent
                    Unit
                }

                "finishToolEvent" -> {
                    val eventId = args!![0] as String
                    val index = events.indexOfFirst { it.eventId == eventId && it.callId == args[1] }
                    if (index < 0) {
                        0
                    } else {
                        events[index] = events[index].copy(
                            result = args[2] as String,
                            resultType = args[3] as String,
                            status = args[4] as String,
                            isError = args[5] as Boolean,
                            completedAt = args[6] as Long,
                            error = args[7] as String?
                        )
                        1
                    }
                }

                "getToolEventById" -> events.firstOrNull { it.eventId == args!![0] }

                "cancelActiveToolEvents" -> Unit

                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Unit::class.java -> Unit
                    else -> null
                }
            }
        }
        return Proxy.newProxyInstance(
            dev.chungjungsoo.gptmobile.data.database.dao.AgentPersistenceDao::class.java.classLoader,
            arrayOf(dev.chungjungsoo.gptmobile.data.database.dao.AgentPersistenceDao::class.java),
            handler
        ) as dev.chungjungsoo.gptmobile.data.database.dao.AgentPersistenceDao
    }
}

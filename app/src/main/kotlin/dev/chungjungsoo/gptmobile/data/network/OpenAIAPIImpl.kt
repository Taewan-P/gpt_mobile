package dev.chungjungsoo.gptmobile.data.network

import dev.chungjungsoo.gptmobile.data.dto.openai.request.ChatCompletionRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.request.CompactResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.request.CompactResponsesResult
import dev.chungjungsoo.gptmobile.data.dto.openai.request.ResponsesRequest
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ChatCompletionChunk
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ErrorDetail
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponsesStreamEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.UnknownEvent
import dev.chungjungsoo.gptmobile.util.applyPlatformStreamingTimeout
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readLine
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

class OpenAIAPIImpl @Inject constructor(
    private val networkClient: NetworkClient
) : OpenAIAPI {
    override suspend fun uploadFile(
        filePath: String,
        fileName: String,
        mimeType: String,
        config: ProviderRequestConfig
    ): UploadedProviderFile {
        val apiUrl = config.apiUrl
        val endpoint = if (apiUrl.endsWith("/")) "${apiUrl}files" else "$apiUrl/files"
        return networkClient().preparePost(endpoint) {
            config.token?.let { bearerAuth(it) }
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("purpose", "user_data")
                        append(
                            "file",
                            File(filePath).readBytes(),
                            Headers.build {
                                append(HttpHeaders.ContentType, mimeType)
                                append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                            }
                        )
                    }
                )
            )
        }.execute { response ->
            val responseBody = response.body<String>()
            if (!response.status.isSuccess()) {
                throw IllegalStateException(openAiFailureMessage(response.status.value, responseBody))
            }
            val uploadResponse = try {
                NetworkClient.openAIJson.decodeFromString<OpenAIFileResponse>(responseBody)
            } catch (_: SerializationException) {
                throw IllegalStateException("HTTP ${response.status.value}: $responseBody")
            }
            UploadedProviderFile(
                id = uploadResponse.id,
                mimeType = uploadResponse.mimeType ?: mimeType,
                name = uploadResponse.filename
            )
        }
    }

    override suspend fun isFileAvailable(fileId: String, config: ProviderRequestConfig): Boolean {
        val apiUrl = config.apiUrl
        val endpoint = if (apiUrl.endsWith("/")) "${apiUrl}files/$fileId" else "$apiUrl/files/$fileId"
        return try {
            networkClient().prepareGet(endpoint) {
                config.token?.let { bearerAuth(it) }
            }.execute { response ->
                response.status.isSuccess()
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun streamChatCompletion(
        request: ChatCompletionRequest,
        timeoutSeconds: Int,
        config: ProviderRequestConfig
    ): Flow<ChatCompletionChunk> = flow {
        val apiUrl = config.apiUrl
        val endpoint = if (apiUrl.endsWith("/")) "${apiUrl}chat/completions" else "$apiUrl/chat/completions"

        networkClient().preparePost(endpoint) {
            retryGenerationRequest()
            applyPlatformStreamingTimeout(timeoutSeconds)
            contentType(ContentType.Application.Json)
            val encodedRequest = NetworkClient.openAIJson.encodeToString(request)
            setBody(
                if (config.mistralChatCompletions) mistralChatCompletionPayload(encodedRequest) else encodedRequest
            )
            accept(ContentType.Text.EventStream)
            config.token?.let { bearerAuth(it) }
        }.execute { response ->
            if (!response.status.isSuccess()) {
                val errorBody = response.body<String>()
                throwIfToolDefinitionsRejected(response.status.value, !request.tools.isNullOrEmpty(), errorBody)

                val errorMessage = openAiFailureMessage(response.status.value, errorBody)

                emit(
                    ChatCompletionChunk(
                        error = ErrorDetail(
                            message = errorMessage,
                            type = "http_error",
                            code = response.status.value.toString()
                        )
                    )
                )
                return@execute
            }

            // Success - read SSE stream
            val channel = response.bodyAsChannel()
            while (!channel.isClosedForRead) {
                val line = channel.readLine() ?: break

                if (line.startsWith("data: ")) {
                    val data = line.removePrefix("data: ").trim()
                    // OpenAI sends "[DONE]" as final message
                    if (data == "[DONE]") break

                    val payload = if (config.mistralChatCompletions) {
                        normalizeMistralChatCompletionChunk(data)
                    } else {
                        data
                    }
                    val chunk = try {
                        NetworkClient.openAIJson.decodeFromString<ChatCompletionChunk>(payload)
                    } catch (_: SerializationException) {
                        // Skip malformed chunks.
                        continue
                    }
                    emit(chunk)
                }
            }
        }
    }.catch { e ->
        if (e !is Exception || e is CancellationException || e is dev.chungjungsoo.gptmobile.data.agent.ToolDefinitionsRejectedException) throw e
        val errorMessage = when (e) {
            is java.net.UnknownHostException -> "Network error: Unable to resolve host."
            is java.nio.channels.UnresolvedAddressException -> "Network error: Unable to resolve address. Check your internet connection."
            is java.net.ConnectException -> "Network error: Connection refused. Check the API URL."
            is HttpRequestTimeoutException -> "Request timed out."
            is java.net.SocketTimeoutException -> "Response timed out while waiting for the next chunk."
            is javax.net.ssl.SSLException -> "Network error: SSL/TLS connection failed."
            else -> e.message ?: "Unknown network error"
        }
        emit(
            ChatCompletionChunk(
                error = ErrorDetail(
                    message = errorMessage,
                    type = "network_error"
                )
            )
        )
    }.flowOn(Dispatchers.IO)

    override fun streamResponses(
        request: ResponsesRequest,
        timeoutSeconds: Int,
        config: ProviderRequestConfig
    ): Flow<ResponsesStreamEvent> {
        if (config.resumableReplies) {
            return networkClient.streamResumableResponses(
                request,
                timeoutSeconds,
                config,
                config.onUnconfirmedRemoteCancellation
            )
        }
        return flow {
            val apiUrl = config.apiUrl
            val endpoint = if (apiUrl.endsWith("/")) "${apiUrl}responses" else "$apiUrl/responses"

            networkClient().preparePost(endpoint) {
                retryGenerationRequest()
                applyPlatformStreamingTimeout(timeoutSeconds)
                contentType(ContentType.Application.Json)
                setBody(NetworkClient.openAIJson.encodeToString(request))
                accept(ContentType.Text.EventStream)
                config.token?.let { bearerAuth(it) }
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    val errorBody = response.body<String>()
                    throwIfToolDefinitionsRejected(response.status.value, !request.tools.isNullOrEmpty(), errorBody)

                    val errorMessage = openAiFailureMessage(response.status.value, errorBody)

                    emit(ResponseErrorEvent(message = errorMessage, code = response.status.value.toString()))
                    return@execute
                }

                // Success - read SSE stream
                val channel = response.bodyAsChannel()
                while (!channel.isClosedForRead) {
                    val line = channel.readLine() ?: break

                    if (line.startsWith("data: ")) {
                        val data = line.removePrefix("data: ").trim()
                        if (data == "[DONE]") break

                        val streamEvent = try {
                            NetworkClient.openAIJson.decodeFromString<ResponsesStreamEvent>(data)
                        } catch (_: SerializationException) {
                            UnknownEvent
                        }
                        emit(streamEvent)
                    }
                }
            }
        }.catch { e ->
            if (e !is Exception || e is CancellationException || e is dev.chungjungsoo.gptmobile.data.agent.ToolDefinitionsRejectedException) throw e
            val errorMessage = when (e) {
                is java.net.UnknownHostException -> "Network error: Unable to resolve host."
                is java.nio.channels.UnresolvedAddressException -> "Network error: Unable to resolve address. Check your internet connection."
                is java.net.ConnectException -> "Network error: Connection refused. Check the API URL."
                is HttpRequestTimeoutException -> "Request timed out."
                is java.net.SocketTimeoutException -> "Response timed out while waiting for the next chunk."
                is javax.net.ssl.SSLException -> "Network error: SSL/TLS connection failed."
                else -> e.message ?: "Unknown network error"
            }
            emit(
                ResponseErrorEvent(
                    message = errorMessage,
                    code = "network_error"
                )
            )
        }.flowOn(Dispatchers.IO)
    }

    override suspend fun compactResponses(
        request: CompactResponsesRequest,
        timeoutSeconds: Int,
        config: ProviderRequestConfig
    ): CompactResponsesResult {
        val apiUrl = config.apiUrl
        val endpoint = if (apiUrl.endsWith("/")) "${apiUrl}responses/compact" else "$apiUrl/responses/compact"
        return networkClient().preparePost(endpoint) {
            retryGenerationRequest()
            applyPlatformStreamingTimeout(timeoutSeconds)
            contentType(ContentType.Application.Json)
            setBody(NetworkClient.openAIJson.encodeToString(request))
            config.token?.let { bearerAuth(it) }
        }.execute { response ->
            val responseBody = response.body<String>()
            if (!response.status.isSuccess()) {
                throw IllegalStateException(openAiFailureMessage(response.status.value, responseBody))
            }
            try {
                NetworkClient.openAIJson.decodeFromString<CompactResponsesResult>(responseBody)
            } catch (_: SerializationException) {
                throw IllegalStateException("HTTP ${response.status.value}: $responseBody")
            }
        }
    }

    private fun openAiFailureMessage(statusCode: Int, errorBody: String): String = try {
        NetworkClient.openAIJson.decodeFromString<OpenAIErrorResponse>(errorBody).error.message
    } catch (_: Exception) {
        "HTTP $statusCode: $errorBody"
    }
}

@Serializable
internal data class OpenAIErrorResponse(
    val error: OpenAIError
)

@Serializable
internal data class OpenAIError(
    val message: String,
    val type: String? = null,
    val param: String? = null,
    val code: String? = null
)

@Serializable
internal data class OpenAIFileResponse(
    val id: String,
    val filename: String? = null,
    @kotlinx.serialization.SerialName("mime_type")
    val mimeType: String? = null
)

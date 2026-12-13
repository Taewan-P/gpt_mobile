package dev.chungjungsoo.gptmobile.data.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

internal fun mistralChatCompletionPayload(encodedRequest: String): String {
    val root = runCatching { NetworkClient.openAIJson.parseToJsonElement(encodedRequest) as? JsonObject }.getOrNull()
        ?: return encodedRequest
    val messages = root["messages"] as? JsonArray ?: return encodedRequest
    var changed = false
    val rewrittenMessages = JsonArray(
        messages.map { message ->
            val messageObject = message as? JsonObject ?: return@map message
            val content = messageObject["content"] as? JsonArray ?: return@map message
            val parts = JsonArray(
                content.map { part ->
                    val rewritten = rewriteMistralImagePart(part)
                    if (rewritten != part) changed = true
                    rewritten
                }
            )
            if (!changed) message else messageObject.replacing("content", parts)
        }
    )
    if (!changed) return encodedRequest
    return root.replacing("messages", rewrittenMessages).toString()
}

internal fun normalizeMistralChatCompletionChunk(data: String): String {
    val root = runCatching { NetworkClient.openAIJson.parseToJsonElement(data) as? JsonObject }.getOrNull()
        ?: return data
    val choices = root["choices"] as? JsonArray ?: return data
    var changed = false
    val rewrittenChoices = JsonArray(
        choices.map { choice ->
            val choiceObject = choice as? JsonObject ?: return@map choice
            val delta = choiceObject["delta"] as? JsonObject ?: return@map choice
            val content = delta["content"] as? JsonArray ?: return@map choice
            changed = true
            choiceObject.replacing("delta", delta.withMistralContent(content))
        }
    )
    if (!changed) return data
    return root.replacing("choices", rewrittenChoices).toString()
}

private fun rewriteMistralImagePart(part: JsonElement): JsonElement {
    val partObject = part as? JsonObject ?: return part
    if (partObject.string("type") != "image_url") return part
    val image = partObject["image_url"] as? JsonObject ?: return part
    val url = image.string("url") ?: return part
    return partObject.replacing("image_url", JsonPrimitive(url))
}

private fun JsonObject.withMistralContent(content: JsonArray): JsonObject {
    val thinking = StringBuilder()
    val text = StringBuilder()
    content.forEach { part ->
        val partObject = part as? JsonObject ?: return@forEach
        when (partObject.string("type")) {
            "thinking" -> appendMistralThinking(partObject["thinking"], thinking)
            "text" -> partObject.string("text")?.let(text::append)
        }
    }
    return buildJsonObject {
        for ((key, value) in this@withMistralContent) {
            if (key != "content" && key != "reasoning") put(key, value)
        }
        if (text.isNotEmpty()) put("content", JsonPrimitive(text.toString()))
        val existingReasoning = string("reasoning")
        val reasoning = existingReasoning?.takeIf { it.isNotEmpty() } ?: thinking.toString().takeIf { it.isNotEmpty() }
        if (reasoning != null) put("reasoning", JsonPrimitive(reasoning))
    }
}

private fun appendMistralThinking(element: JsonElement?, out: StringBuilder) {
    when (element) {
        is JsonArray -> element.forEach { chunk ->
            val chunkObject = chunk as? JsonObject ?: return@forEach
            if (chunkObject.string("type") == "text") chunkObject.string("text")?.let(out::append)
        }

        is JsonPrimitive -> element.contentOrNull?.let(out::append)

        else -> Unit
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.replacing(key: String, value: JsonElement): JsonObject = buildJsonObject {
    var replaced = false
    for ((entryKey, entryValue) in this@replacing) {
        if (entryKey == key) {
            put(entryKey, value)
            replaced = true
        } else {
            put(entryKey, entryValue)
        }
    }
    if (!replaced) put(key, value)
}

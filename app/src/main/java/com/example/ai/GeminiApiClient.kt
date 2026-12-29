package com.example.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class GeminiMessage(
    val role: String,
    val text: String
)

class GeminiApiException(
    val statusCode: Int,
    message: String,
    val isTransient: Boolean
) : Exception(message)

class GeminiApiClient(
    private val apiKeyProvider: () -> String,
    private val baseUrl: String = DEFAULT_BASE_URL
) {

    fun streamGenerateContent(
        modelName: String,
        thinkingLevel: String,
        systemInstruction: String,
        history: List<GeminiMessage>,
        userPrompt: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000
    ): Flow<String> = channelFlow {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw GeminiApiException(
                statusCode = 0,
                message = "Enter your Gemini API key in Editor Settings.",
                isTransient = false
            )
        }

        require(modelName.matches(Regex("[a-zA-Z0-9._-]+"))) { "Invalid model name" }
        val endpoint = "${baseUrl.trimEnd('/')}/models/$modelName:streamGenerateContent?alt=sse"
        val requestBody = buildRequestJson(
            thinkingLevel = thinkingLevel,
            systemInstruction = systemInstruction,
            history = history,
            userPrompt = userPrompt
        )

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doInput = true
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { connection.disconnect() }
        }

        try {
            connection.outputStream.use { out ->
                out.write(requestBody.toByteArray(Charsets.UTF_8))
                out.flush()
            }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                val rawError = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { reader ->
                        val buf = CharArray(65_536)
                        val sb = StringBuilder()
                        while (sb.length < 65_536) {
                            val read = reader.read(buf, 0, minOf(buf.size, 65_536 - sb.length))
                            if (read <= 0) break
                            sb.append(buf, 0, read)
                        }
                        sb.toString()
                    }
                    .orEmpty()
                throw parseHttpError(statusCode, rawError)
            }

            val reader = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8))
            reader.use { br ->
                val dataBuffer = StringBuilder()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = br.readLine() ?: break
                    if (line.isEmpty()) {
                        if (dataBuffer.isNotEmpty()) {
                            val chunkText = extractTextFromSsePayload(dataBuffer.toString())
                            dataBuffer.clear()
                            if (chunkText.isNotEmpty()) {
                                send(chunkText)
                            }
                        }
                    } else if (line.startsWith("data:")) {
                        if (dataBuffer.isNotEmpty()) dataBuffer.append('\n')
                        dataBuffer.append(line.removePrefix("data:").trimStart())
                    }
                }
                if (dataBuffer.isNotEmpty()) {
                    val chunkText = extractTextFromSsePayload(dataBuffer.toString())
                    if (chunkText.isNotEmpty()) {
                        send(chunkText)
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            throw GeminiApiException(
                statusCode = 504,
                message = "Request timed out while contacting Gemini API.",
                isTransient = true
            )
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw GeminiApiException(503, "Unable to reach the AI service. Check your connection and try again.", true)
        } finally {
            cancellationWatcher.cancel()
            connection.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

        private val TRANSIENT_STATUS_CODES = setOf(408, 429, 500, 502, 503, 504)
        private val NON_TRANSIENT_STATUS_CODES = setOf(400, 401, 403, 404)
        private val TRANSIENT_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )

        internal fun buildRequestJson(
            thinkingLevel: String,
            systemInstruction: String,
            history: List<GeminiMessage>,
            userPrompt: String
        ): String {
            val contentsArray = JSONArray()
            history.forEach { msg ->
                contentsArray.put(
                    JSONObject().apply {
                        put("role", msg.role)
                        put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                    }
                )
            }
            contentsArray.put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                }
            )

            return JSONObject().apply {
                if (systemInstruction.isNotBlank()) {
                    put(
                        "systemInstruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", systemInstruction))
                        )
                    )
                }
                put("contents", contentsArray)
                put(
                    "generationConfig",
                    JSONObject().put(
                        "thinkingConfig",
                        JSONObject().put("thinkingLevel", thinkingLevel)
                    )
                )
            }.toString()
        }

        internal fun extractTextFromSsePayload(payload: String): String {
            val trimmed = payload.trim()
            if (trimmed.isEmpty() || trimmed == "[DONE]") return ""
            return try {
                val root = JSONObject(trimmed)
                root.optJSONObject("error")?.let { error ->
                    throw parseHttpError(error.optInt("code", 503), root.toString())
                }
                val blocked = root.optJSONObject("promptFeedback")?.optNonNullString("blockReason").orEmpty()
                if (blocked.isNotEmpty()) throw GeminiApiException(422, "AI request was blocked by the provider ($blocked).", false)
                val candidates = root.optJSONArray("candidates") ?: return ""
                if (candidates.length() == 0) return ""
                val finishReason = candidates.optJSONObject(0)?.optNonNullString("finishReason").orEmpty()
                if (finishReason.isNotEmpty() && finishReason != "STOP" && finishReason != "FINISH_REASON_UNSPECIFIED") {
                    throw GeminiApiException(422, "AI response was incomplete ($finishReason). Please try a smaller request.", false)
                }
                val parts = candidates.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?: return ""
                buildString {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        val text = part.optNonNullString("text")
                        if (text.isNotEmpty()) append(text)
                    }
                }
            } catch (error: GeminiApiException) {
                throw error
            } catch (_: Exception) {
                throw GeminiApiException(502, "AI service returned an invalid stream. Please try again.", true)
            }
        }

        private fun JSONObject.optNonNullString(key: String): String =
            if (isNull(key)) "" else optString(key, "")

        internal fun parseHttpError(statusCode: Int, rawBody: String): GeminiApiException {
            var parsedMessage = ""
            var parsedStatus = ""
            if (rawBody.isNotBlank()) {
                try {
                    val errObj = JSONObject(rawBody).optJSONObject("error")
                    if (errObj != null) {
                        parsedMessage = errObj.optNonNullString("message").trim()
                        parsedStatus = errObj.optNonNullString("status").trim()
                    }
                } catch (_: Exception) {
                    // Fall back to HTTP status message if response is not JSON.
                }
            }
            val displayMessage = when {
                parsedMessage.isNotEmpty() -> "Gemini API error ($statusCode): $parsedMessage"
                rawBody.isNotBlank() -> "Gemini API error ($statusCode): ${rawBody.take(240)}"
                else -> "Gemini API request failed with HTTP $statusCode."
            }
            val lower = "$parsedMessage $parsedStatus".lowercase()
            val isTransient = when {
                statusCode in TRANSIENT_STATUS_CODES -> true
                statusCode in NON_TRANSIENT_STATUS_CODES -> false
                else -> TRANSIENT_PHRASES.any { it in lower }
            }
            return GeminiApiException(
                statusCode = statusCode,
                message = displayMessage,
                isTransient = isTransient
            )
        }
    }
}

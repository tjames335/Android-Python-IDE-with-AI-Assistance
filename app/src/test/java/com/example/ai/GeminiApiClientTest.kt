package com.example.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class GeminiApiClientTest {
    @Test fun invalidAndErrorStreamsAreReportedRatherThanSilentlyDropped() {
        val malformed = assertThrows(GeminiApiException::class.java) {
            GeminiApiClient.extractTextFromSsePayload("not-json")
        }
        assertTrue(malformed.isTransient)
        val error = assertThrows(GeminiApiException::class.java) {
            GeminiApiClient.extractTextFromSsePayload("""{"error":{"code":429,"message":"Rate limited"}}""")
        }
        assertEquals(429, error.statusCode)
        val truncated = assertThrows(GeminiApiException::class.java) {
            GeminiApiClient.extractTextFromSsePayload("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}""")
        }
        assertFalse(truncated.isTransient)
    }

    @Test
    fun buildRequestJson_includesSystemHistoryAndThinkingLevel() {
        val raw = GeminiApiClient.buildRequestJson(
            thinkingLevel = "LOW",
            systemInstruction = "Be concise.",
            history = listOf(
                GeminiMessage(role = "user", text = "hi"),
                GeminiMessage(role = "model", text = "hello")
            ),
            userPrompt = "write print(1)"
        )

        val json = JSONObject(raw)
        assertEquals(
            "Be concise.",
            json.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        )
        val contents = json.getJSONArray("contents")
        assertEquals(3, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("write print(1)", contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals(
            "LOW",
            json.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel")
        )
    }

    @Test
    fun extractTextFromSsePayload_skipsThoughtsAndDoneMarkers() {
        assertEquals("", GeminiApiClient.extractTextFromSsePayload("[DONE]"))
        val payload = """
            {
              "candidates": [{
                "content": {
                  "parts": [
                    {"text": "internal reasoning", "thought": true},
                    {"text": "print(42)"}
                  ]
                }
              }]
            }
        """.trimIndent()
        assertEquals("print(42)", GeminiApiClient.extractTextFromSsePayload(payload))
    }

    @Test
    fun parseHttpError_classifiesTransientVsAuthErrors() {
        val rateLimited = GeminiApiClient.parseHttpError(
            429,
            """{"error":{"code":429,"message":"Too many requests","status":"RESOURCE_EXHAUSTED"}}"""
        )
        assertTrue(rateLimited.isTransient)
        assertEquals(429, rateLimited.statusCode)
        assertTrue(rateLimited.message.orEmpty().contains("Too many requests"))

        val forbidden = GeminiApiClient.parseHttpError(
            403,
            """{"error":{"code":403,"message":"API key invalid","status":"PERMISSION_DENIED"}}"""
        )
        assertFalse(forbidden.isTransient)
        assertEquals(403, forbidden.statusCode)
    }

    @Test
    fun parseChatSegments_extractsPythonCodeBlockAndFilename() {
        val reply = """
            Here is a quick script:
            ```python
            # filename: demo_plot.py
            print("ok")
            ```
        """.trimIndent()
        val segments = AiChatViewModel.parseChatSegments(reply)
        assertEquals(2, segments.size)
        val codeBlock = segments[1] as ChatSegment.CodeBlock
        assertEquals("python", codeBlock.language)
        assertEquals("demo_plot.py", codeBlock.suggestedFileName)
    }
}

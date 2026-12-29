package com.example.ai

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GeminiApiClientNetworkTest {
    @Test fun missingKeyStopsBeforeNetworkAccess() = runBlocking {
        val client = GeminiApiClient({ " " }, "invalid")
        try {
            client.streamGenerateContent("test", "LOW", "", emptyList(), "hi").toList()
            fail("A key is required")
        } catch (error: GeminiApiException) {
            assertEquals(0, error.statusCode)
            assertFalse(error.isTransient)
        }
    }

    @Test fun directRequestUsesProviderKeyAndStreams() = runBlocking {
        val auth = AtomicReference<String>()
        val providerKey = AtomicReference<String>()
        val body = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/test-model:streamGenerateContent") { exchange ->
            auth.set(exchange.requestHeaders.getFirst("Authorization"))
            providerKey.set(exchange.requestHeaders.getFirst("x-goog-api-key"))
            body.set(exchange.requestBody.bufferedReader().use { it.readText() })
            val bytes = "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hello\"}]}}]}\n\ndata: [DONE]\n\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = GeminiApiClient(
                apiKeyProvider = { "test-key" }, baseUrl = "http://127.0.0.1:${server.address.port}/v1beta",
            )
            val result = client.streamGenerateContent("test-model", "LOW", "", emptyList(), "hi").toList()
            assertEquals(listOf("hello"), result)
            assertNull(auth.get())
            assertEquals("test-key", providerKey.get())
            assertTrue(body.get().contains("hi"))
        } finally { server.stop(0) }
    }

    @Test fun providerRateLimitRemainsTransientForExistingFallback() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.close()
            val bytes = "{\"error\":{\"message\":\"Request limit reached\"}}".toByteArray()
            exchange.sendResponseHeaders(429, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = GeminiApiClient({ "test-key" }, "http://127.0.0.1:${server.address.port}")
            try {
                client.streamGenerateContent("test", "LOW", "", emptyList(), "hi").toList()
                fail("Rate limits must be reported")
            } catch (error: GeminiApiException) {
                assertEquals(429, error.statusCode)
                assertTrue(error.isTransient)
            }
        } finally { server.stop(0) }
    }
}

package com.pypocket.api;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;

class ApiTest {
    private ApiSettings settings() {
        return new ApiSettings("secret-never-return", "project", "app", Set.of("test-model"), 2, 3, 1);
    }
    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest("POST", "/api/ai/models/test-model:streamGenerateContent");
        request.setContentType("application/json");
        request.setContent("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"hello\"}]}]}".getBytes(StandardCharsets.UTF_8));
        return request;
    }
    private GeminiGateway.Reply reply(int status, String text) {
        return new GeminiGateway.Reply(status, new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
    @Test void missingCredentialsNeverReachVerifierOrController() throws Exception {
        var filter = new AuthenticationFilter((id, app) -> { fail("must not verify"); return ""; }, new RequestQuota(settings()));
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request(), response, chain);
        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }
    @Test void alternatePathSpellingsCannotBypassAuthentication() throws Exception {
        var filter = new AuthenticationFilter((id, app) -> { throw new AssertionError(); }, new RequestQuota(settings()));
        for (String path : Set.of("/api;/ai/models/test-model:streamGenerateContent", "/other-route", "/api%2Fai")) {
            var request = new MockHttpServletRequest("POST", path);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertEquals(401, response.getStatus()); assertNull(chain.getRequest());
        }
    }
    @Test void invalidCredentialsAreRejectedWithoutLeakingException() throws Exception {
        var filter = new AuthenticationFilter((id, app) -> { throw new SecurityException("secret-never-return"); }, new RequestQuota(settings()));
        var request = request();
        request.addHeader("Authorization", "Bearer fake"); request.addHeader("X-Firebase-AppCheck", "fake");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertEquals(401, response.getStatus());
        assertFalse(response.getContentAsString().contains("secret-never-return"));
    }
    @Test void validCallerReachesController() throws Exception {
        var filter = new AuthenticationFilter((id, app) -> "uid", new RequestQuota(settings()));
        var request = request();
        request.addHeader("Authorization", "Bearer valid"); request.addHeader("X-Firebase-AppCheck", "valid");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }
    @Test void perUserAndGlobalQuotasAreEnforced() {
        var quota = new RequestQuota(settings());
        assertTrue(quota.allow("one")); assertTrue(quota.allow("one")); assertFalse(quota.allow("one"));
        assertTrue(quota.allow("two")); assertFalse(quota.allow("three"));
    }
    @Test void streamsUnchangedSseAndCapsGeneration() throws Exception {
        var response = new MockHttpServletResponse();
        new AiController(settings(), (model, body) -> {
            assertTrue(body.contains("8192")); assertEquals("test-model", model);
            return reply(200, "data: {\"text\":\"hi\"}\n\n");
        }).stream("test-model", request(), response);
        assertEquals(200, response.getStatus());
        assertEquals("data: {\"text\":\"hi\"}\n\n", response.getContentAsString());
        assertEquals("no", response.getHeader("X-Accel-Buffering"));
    }
    @Test void blocksUnapprovedModels() throws Exception {
        var response = new MockHttpServletResponse();
        new AiController(settings(), (model, body) -> { throw new AssertionError(); })
            .stream("not-allowed", request(), response);
        assertEquals(400, response.getStatus());
    }
    @Test void providerFailureAfterHeadersIsReportedInsideTheStream() throws Exception {
        var response = new MockHttpServletResponse();
        var broken = new java.io.InputStream() {
            private boolean first = true;
            @Override public int read() throws java.io.IOException { throw new java.io.IOException("provider failed"); }
            @Override public int read(byte[] buffer) throws java.io.IOException {
                if (!first) throw new java.io.IOException("provider failed");
                first = false;
                byte[] bytes = "data: {}\n\n".getBytes(StandardCharsets.UTF_8);
                System.arraycopy(bytes, 0, buffer, 0, bytes.length);
                return bytes.length;
            }
        };
        new AiController(settings(), (model, body) -> new GeminiGateway.Reply(200, broken))
            .stream("test-model", request(), response);
        assertTrue(response.getContentAsString().contains("\"code\":503"));
    }
    @Test void blocksOversizedAndMalformedRequests() throws Exception {
        var controller = new AiController(settings(), (model, body) -> { throw new AssertionError(); });
        var request = request(); request.setContent(new byte[AiController.MAX_REQUEST_BYTES + 1]);
        var response = new MockHttpServletResponse();
        controller.stream("test-model", request, response); assertEquals(413, response.getStatus());
        request.setContent("not json".getBytes(StandardCharsets.UTF_8)); response = new MockHttpServletResponse();
        controller.stream("test-model", request, response); assertEquals(400, response.getStatus());
    }
    @Test void upstreamErrorsDoNotLeakProviderBodyOrKey() throws Exception {
        var response = new MockHttpServletResponse();
        new AiController(settings(), (model, body) -> reply(403, "secret-never-return"))
            .stream("test-model", request(), response);
        assertEquals(502, response.getStatus());
        assertFalse(response.getContentAsString().contains("secret-never-return"));
        assertFalse(settings().toString().contains("secret-never-return"));
    }
    @Test void requestCannotInjectToolsOrRemoteFileReferences() {
        assertThrows(RuntimeException.class, () -> AiController.sanitize("{\"contents\":[],\"tools\":[]}"));
        assertThrows(RuntimeException.class, () -> AiController.sanitize("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"fileData\":{\"fileUri\":\"https://example.com\"}}]}]}"));
    }
}

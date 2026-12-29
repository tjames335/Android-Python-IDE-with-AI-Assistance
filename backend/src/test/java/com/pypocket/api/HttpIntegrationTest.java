package com.pypocket.api;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import static org.junit.jupiter.api.Assertions.*;

class HttpIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({AiController.class, AuthenticationFilter.class, RequestQuota.class})
    static class TestApplication {
        @Bean ApiSettings settings() { return new ApiSettings("secret", "project", "app", Set.of("test-model"), 6, 100, 2); }
        @Bean CallerVerifier verifier() { return (id, app) -> {
            if (!id.equals("valid-id") || !app.equals("valid-app")) throw new SecurityException();
            return "uid";
        }; }
        @Bean GeminiGateway gateway() { return (model, body) -> new GeminiGateway.Reply(200,
            new ByteArrayInputStream("data: {\"candidates\":[]}\n\n".getBytes(StandardCharsets.UTF_8))); }
    }

    @Test void realHttpServerEnforcesAuthenticationAndStreamsMappedEndpoint() throws Exception {
        try (var context = new SpringApplicationBuilder(TestApplication.class)
                .run("--server.port=0", "--spring.main.banner-mode=off");
             var client = HttpClient.newHttpClient()) {
            int port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
            var uri = URI.create("http://localhost:" + port + "/api/ai/models/test-model:streamGenerateContent?alt=sse");
            var body = HttpRequest.BodyPublishers.ofString("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"hi\"}]}]}");
            var request = HttpRequest.newBuilder(uri).header("Content-Type", "application/json").POST(body).build();
            assertEquals(401, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
            request = HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
                .header("Authorization", "Bearer valid-id").header("X-Firebase-AppCheck", "valid-app").POST(body).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertTrue(response.headers().firstValue("content-type").orElse("").startsWith("text/event-stream"));
            assertEquals("data: {\"candidates\":[]}\n\n", response.body());
            var health = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, health.statusCode());
        }
    }
}

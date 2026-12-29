package com.pypocket.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
public class GoogleGeminiGateway implements GeminiGateway {
    private final ApiSettings settings;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    public GoogleGeminiGateway(ApiSettings settings) { this.settings = settings; }

    @jakarta.annotation.PreDestroy
    public void close() { client.close(); }

    @Override public Reply stream(String model, String body) throws Exception {
        // The upstream host and credentials are controlled exclusively by the server.
        var request = HttpRequest.newBuilder(URI.create(
            "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":streamGenerateContent?alt=sse"))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
            .header("Accept", "text/event-stream").header("x-goog-api-key", settings.geminiApiKey())
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        return new Reply(response.statusCode(), response.body());
    }
}

package com.pypocket.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AiController {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AiController.class);
    static final int MAX_REQUEST_BYTES = 262_144;
    private final ApiSettings settings;
    private final GeminiGateway gateway;
    private final Semaphore streams;
    private final java.util.concurrent.ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon().name("gemini-deadline").factory());

    public AiController(ApiSettings settings, GeminiGateway gateway) {
        this.settings = settings;
        this.gateway = gateway;
        this.streams = new Semaphore(settings.maxConcurrentStreams());
    }

    @jakarta.annotation.PreDestroy
    public void close() { deadlines.shutdownNow(); }

    @PostMapping(value = "/api/ai/models/{model}:streamGenerateContent", consumes = "application/json")
    public void stream(@PathVariable String model, HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!model.matches("[a-zA-Z0-9._-]+") || !settings.allowedModels().contains(model)) {
            ApiErrors.send(response, 400, "Model is not allowed"); return;
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
        if (bytes.length > MAX_REQUEST_BYTES) { ApiErrors.send(response, 413, "AI context is too large"); return; }
        String body;
        try { body = sanitize(new String(bytes, StandardCharsets.UTF_8)); }
        catch (RuntimeException invalid) { ApiErrors.send(response, 400, "Invalid AI request"); return; }
        if (!streams.tryAcquire()) { ApiErrors.send(response, 503, "AI service is busy. Please try again."); return; }
        try (var reply = gateway.stream(model, body)) {
            if (reply.status() < 200 || reply.status() >= 300) {
                log.warn("AI provider returned HTTP {} for model {}", reply.status(), model);
                int status = reply.status() == 429 ? 429 : reply.status() >= 500 ? 503 : 502;
                ApiErrors.send(response, status, "AI provider could not complete the request"); return;
            }
            var deadline = deadlines.schedule(() -> {
                try { reply.close(); } catch (IOException ignored) { }
            }, 55, TimeUnit.SECONDS);
            try {
                response.setContentType("text/event-stream");
                response.setCharacterEncoding("UTF-8");
                response.setHeader("X-Accel-Buffering", "no");
                var output = response.getOutputStream();
                byte[] buffer = new byte[4096];
                long total = 0;
                int count;
                while ((count = reply.body().read(buffer)) != -1) {
                    total += count;
                    if (total > 2_097_152) throw new IOException("Response limit reached");
                    output.write(buffer, 0, count);
                    output.flush();
                }
            } finally { deadline.cancel(false); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            ApiErrors.send(response, 503, "AI service interrupted");
        } catch (Exception failure) {
            log.warn("AI stream failed for model {} ({})", model, failure.getClass().getSimpleName());
            if (response.isCommitted()) ApiErrors.streamFailure(response);
            else ApiErrors.send(response, 503, "AI service is temporarily unavailable");
        } finally { streams.release(); }
    }

    static String sanitize(String body) {
        JsonObject json = JsonParser.parseString(body).getAsJsonObject();
        if (!Set.of("contents", "systemInstruction", "generationConfig").containsAll(json.keySet()))
            throw new IllegalArgumentException();
        var contents = json.getAsJsonArray("contents");
        if (contents == null || contents.isEmpty() || contents.size() > 100) throw new IllegalArgumentException();
        for (var content : contents) {
            var item = content.getAsJsonObject();
            if (!Set.of("role", "parts").containsAll(item.keySet())) throw new IllegalArgumentException();
            if (!Set.of("user", "model").contains(item.get("role").getAsString())) throw new IllegalArgumentException();
            validateParts(item);
        }
        if (json.has("systemInstruction")) {
            var sys = json.getAsJsonObject("systemInstruction");
            if (!Set.of("parts", "role").containsAll(sys.keySet())) throw new IllegalArgumentException();
            validateParts(sys);
        }
        JsonObject config = json.has("generationConfig") ? json.getAsJsonObject("generationConfig") : new JsonObject();
        if (!Set.of("thinkingConfig", "maxOutputTokens").containsAll(config.keySet())) throw new IllegalArgumentException();
        if (config.has("thinkingConfig")) {
            var thinking = config.getAsJsonObject("thinkingConfig");
            if (!Set.of("thinkingLevel", "thinkingBudget").containsAll(thinking.keySet()))
                throw new IllegalArgumentException();
            if (thinking.has("thinkingLevel") && (!thinking.get("thinkingLevel").isJsonPrimitive()
                    || !thinking.get("thinkingLevel").getAsJsonPrimitive().isString()
                    || !Set.of("MINIMAL", "LOW", "MEDIUM", "HIGH").contains(thinking.get("thinkingLevel").getAsString())))
                throw new IllegalArgumentException();
            if (thinking.has("thinkingBudget")) {
                if (!thinking.get("thinkingBudget").isJsonPrimitive()
                        || !thinking.get("thinkingBudget").getAsJsonPrimitive().isNumber())
                    throw new IllegalArgumentException();
                int budget = thinking.get("thinkingBudget").getAsInt();
                if (budget < 0 || budget > 8192) throw new IllegalArgumentException();
            }
        }
        int maxTokens = 8192;
        if (config.has("maxOutputTokens")) {
            if (!config.get("maxOutputTokens").isJsonPrimitive()
                    || !config.get("maxOutputTokens").getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException();
            int requested = config.get("maxOutputTokens").getAsInt();
            if (requested < 1) throw new IllegalArgumentException();
            maxTokens = Math.min(requested, 8192);
        }
        config.addProperty("maxOutputTokens", maxTokens);
        json.add("generationConfig", config);
        return json.toString();
    }

    private static void validateParts(JsonObject content) {
        var parts = content.getAsJsonArray("parts");
        if (parts == null || parts.isEmpty()) throw new IllegalArgumentException();
        for (var part : parts) {
            var object = part.getAsJsonObject();
            if (!object.keySet().equals(Set.of("text")) || !object.get("text").isJsonPrimitive()
                    || !object.get("text").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
        }
    }
}

package com.pypocket.api;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

final class ApiErrors {
    private ApiErrors() {}
    static void send(HttpServletResponse response, int status, String message) throws IOException {
        if (response.isCommitted()) return;
        response.setStatus(status);
        response.setContentType("application/json");
        response.getOutputStream().write(("{\"error\":{\"message\":\"" + message + "\"}}")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static void streamFailure(HttpServletResponse response) {
        try {
            response.getOutputStream().write(
                "\n\ndata: {\"error\":{\"code\":503,\"message\":\"AI stream interrupted. Please try again.\"}}\n\n"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            response.getOutputStream().flush();
        } catch (IOException disconnected) {
            // The client may already have cancelled or disconnected.
        }
    }
}

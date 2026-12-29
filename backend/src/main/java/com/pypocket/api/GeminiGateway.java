package com.pypocket.api;

import java.io.InputStream;

public interface GeminiGateway {
    record Reply(int status, InputStream body) implements AutoCloseable {
        @Override public void close() throws java.io.IOException { body.close(); }
    }
    Reply stream(String model, String body) throws Exception;
}

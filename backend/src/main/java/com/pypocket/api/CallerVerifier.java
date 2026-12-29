package com.pypocket.api;

public interface CallerVerifier {
    String verify(String idToken, String appCheckToken) throws Exception;
}

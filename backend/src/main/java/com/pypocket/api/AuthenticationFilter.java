package com.pypocket.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class AuthenticationFilter extends OncePerRequestFilter {
    private final CallerVerifier verifier;
    private final RequestQuota quota;

    public AuthenticationFilter(CallerVerifier verifier, RequestQuota quota) {
        this.verifier = verifier;
        this.quota = quota;
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        // Protect every route except health; raw path-prefix checks can miss normalized/matrix paths.
        if (request.getMethod().equals("GET") && request.getRequestURI().equals("/actuator/health")) {
            chain.doFilter(request, response); return;
        }
        String bearer = request.getHeader("Authorization");
        String appCheck = request.getHeader("X-Firebase-AppCheck");
        if (bearer == null || !bearer.startsWith("Bearer ") || appCheck == null || appCheck.isBlank()) {
            ApiErrors.send(response, 401, "Authentication required"); return;
        }
        String token = bearer.substring(7);
        if (token.isBlank()) {
            ApiErrors.send(response, 401, "Authentication required"); return;
        }
        String uid;
        try { uid = verifier.verify(token, appCheck); }
        catch (Exception invalid) { ApiErrors.send(response, 401, "Authentication failed"); return; }
        if (!quota.allow(uid)) {
            response.setHeader("Retry-After", "60");
            ApiErrors.send(response, 429, "AI request limit reached. Please try again later."); return;
        }
        chain.doFilter(request, response);
    }
}

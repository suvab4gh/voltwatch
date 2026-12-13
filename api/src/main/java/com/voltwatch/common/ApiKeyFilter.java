package com.voltwatch.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Checks X-API-KEY on the endpoints devices and admins write to.
 * Acknowledge is left open on purpose: the dashboard runs in the browser, and any
 * key put in its JavaScript would be public. v1 has no user login (see README).
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

    private final byte[] expectedKey;

    public ApiKeyFilter(@Value("${voltwatch.api-key}") String apiKey) {
        this.expectedKey = apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Decoded and without ";params", i.e. the same path Spring uses to pick the controller.
        // The raw URI would let "/api/v1/readings;x=1" reach the controller without a key.
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        boolean protectedPath = path.equals("/api/v1/devices") || path.equals("/api/v1/readings")
                || path.equals("/api/v1/health");
        return !("POST".equals(request.getMethod()) && protectedPath);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader("X-API-KEY");
        // constant-time compare, so the key can't be guessed from response timing
        if (key == null || !MessageDigest.isEqual(expectedKey, key.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"status\":401,\"error\":\"UNAUTHORIZED\",\"details\":[\"Missing or wrong X-API-KEY header\"]}");
            return;
        }
        chain.doFilter(request, response);
    }
}


package com.hookflow.security;

import com.hookflow.security.entity.ApiKey;
import com.hookflow.security.repository.ApiKeyRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication
        .WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyGenerator apiKeyGenerator;

    public ApiKeyAuthenticationFilter(
            ApiKeyRepository apiKeyRepository,
            ApiKeyGenerator apiKeyGenerator
    ) {
        this.apiKeyRepository = apiKeyRepository;
        this.apiKeyGenerator = apiKeyGenerator;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String rawKey = request.getHeader("X-API-Key");

        if (rawKey == null || rawKey.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            if (!rawKey.startsWith("hf_live_")) {
                reject(response);
                return;
            }

            String value = rawKey.substring("hf_live_".length());
            int separator = value.indexOf('.');

            if (separator <= 0 || separator == value.length() - 1) {
                reject(response);
                return;
            }

            String keyId = value.substring(0, separator);
            String secret = value.substring(separator + 1);

            ApiKey apiKey = apiKeyRepository.findByKeyId(keyId)
                    .orElse(null);

            if (apiKey == null || apiKey.isRevoked()) {
                reject(response);
                return;
            }

            String providedHash = apiKeyGenerator.hash(secret);

            boolean matches = MessageDigest.isEqual(
                    providedHash.getBytes(StandardCharsets.UTF_8),
                    apiKey.getKeyHash().getBytes(StandardCharsets.UTF_8)
            );

            if (!matches || !apiKey.getTenant().isActive()) {
                reject(response);
                return;
            }

            TenantPrincipal principal = new TenantPrincipal(
                    apiKey.getTenant().getId(),
                    apiKey.getTenant().getName()
            );

            var authentication =
                    new UsernamePasswordAuthenticationToken(
                            principal,
                            null,
                            java.util.List.of()
                    );

            authentication.setDetails(
                    new WebAuthenticationDetailsSource()
                            .buildDetails(request)
            );

            SecurityContextHolder.getContext()
                    .setAuthentication(authentication);

        } catch (RuntimeException exception) {
            SecurityContextHolder.clearContext();
            reject(response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response)
            throws IOException {

        SecurityContextHolder.clearContext();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.getWriter().write(
                "{\"error\":\"Invalid or inactive API key\"}"
        );
    }
}

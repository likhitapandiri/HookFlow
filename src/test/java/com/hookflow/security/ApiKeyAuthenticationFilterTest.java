package com.hookflow.security;

import com.hookflow.security.entity.ApiKey;
import com.hookflow.security.repository.ApiKeyRepository;
import com.hookflow.tenant.entity.Tenant;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiKeyAuthenticationFilterTest {

    @Mock
    private ApiKeyRepository apiKeyRepository;

    @Mock
    private FilterChain filterChain;

    private final ApiKeyGenerator apiKeyGenerator = new ApiKeyGenerator();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void passesThroughWithoutAuthenticationWhenHeaderMissing() throws Exception {
        var filter = new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyGenerator);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void authenticatesValidApiKeyForActiveTenant() throws Exception {
        var filter = new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyGenerator);
        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();

        UUID tenantId = UUID.randomUUID();
        Tenant tenant = new Tenant("Acme Corp", Instant.now());
        ReflectionTestUtils.setField(tenant, "id", tenantId);

        ApiKey apiKey = new ApiKey(tenant, generated.keyId(), generated.hash(), "Default", Instant.now());
        when(apiKeyRepository.findByKeyId(generated.keyId())).thenReturn(Optional.of(apiKey));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", generated.rawKey());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new TenantPrincipal(tenantId, "Acme Corp"));
    }

    @Test
    void rejectsInvalidPrefix() throws Exception {
        var filter = new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyGenerator);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", "bad_prefix_key.secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void rejectsRevokedKey() throws Exception {
        var filter = new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyGenerator);
        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();

        Tenant tenant = new Tenant("Acme Corp", Instant.now());
        ApiKey apiKey = new ApiKey(tenant, generated.keyId(), generated.hash(), "Default", Instant.now());
        apiKey.revoke(Instant.now());
        when(apiKeyRepository.findByKeyId(generated.keyId())).thenReturn(Optional.of(apiKey));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", generated.rawKey());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void rejectsInactiveTenant() throws Exception {
        var filter = new ApiKeyAuthenticationFilter(apiKeyRepository, apiKeyGenerator);
        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();

        Tenant tenant = new Tenant("Acme Corp", Instant.now());
        tenant.deactivate();
        ApiKey apiKey = new ApiKey(tenant, generated.keyId(), generated.hash(), "Default", Instant.now());
        when(apiKeyRepository.findByKeyId(generated.keyId())).thenReturn(Optional.of(apiKey));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-API-Key", generated.rawKey());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(filterChain, never()).doFilter(request, response);
    }
}

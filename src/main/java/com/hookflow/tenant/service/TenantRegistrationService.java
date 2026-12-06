
package com.hookflow.tenant.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.security.ApiKeyGenerator;
import com.hookflow.security.entity.ApiKey;
import com.hookflow.security.repository.ApiKeyRepository;
import com.hookflow.tenant.dto.TenantRegistrationResponse;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TenantRegistrationService {

    private final TenantRepository tenantRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyGenerator apiKeyGenerator;
    private final TimeService timeService;

    public TenantRegistrationService(
            TenantRepository tenantRepository,
            ApiKeyRepository apiKeyRepository,
            ApiKeyGenerator apiKeyGenerator,
            TimeService timeService
    ) {
        this.tenantRepository = tenantRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.apiKeyGenerator = apiKeyGenerator;
        this.timeService = timeService;
    }

    @Transactional
    public TenantRegistrationResponse register(String name) {

        Tenant tenant = new Tenant(name, timeService.now());

        tenant = tenantRepository.save(tenant);

        ApiKeyGenerator.GeneratedApiKey generated =
                apiKeyGenerator.generate();

        ApiKey apiKey = new ApiKey(
                tenant,
                generated.keyId(),
                generated.hash(),
                "Default API key",
                timeService.now()
        );

        apiKeyRepository.save(apiKey);

        return new TenantRegistrationResponse(
                tenant.getId(),
                tenant.getName(),
                generated.rawKey()
        );
    }
}


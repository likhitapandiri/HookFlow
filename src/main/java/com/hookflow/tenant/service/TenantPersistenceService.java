package com.hookflow.tenant.service;

import com.hookflow.common.exception.ResourceNotFoundException;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;
import com.hookflow.common.time.TimeService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class TenantPersistenceService {

    private final TenantRepository tenantRepository;
    private final TimeService timeService;

    public TenantPersistenceService(
            TenantRepository tenantRepository,
            TimeService timeService) {

        this.tenantRepository = tenantRepository;
        this.timeService = timeService;
    }

    @Transactional
    public Tenant createTenant(String name) {

        Tenant tenant = new Tenant(
                name,
                timeService.now()
        );

        return tenantRepository.save(tenant);
    }

    @Transactional(readOnly = true)
    public Tenant getTenant(UUID id) {

        return tenantRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Tenant not found")
                );
    }

    @Transactional(readOnly = true)
    public List<Tenant> getAllTenants() {
        return tenantRepository.findAll();
    }
}
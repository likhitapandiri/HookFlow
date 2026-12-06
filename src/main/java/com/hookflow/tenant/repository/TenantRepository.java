package com.hookflow.tenant.repository;

import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.entity.TenantStatus;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TenantRepository
        extends JpaRepository<Tenant, UUID> {

    List<Tenant> findByStatus(TenantStatus status);

    boolean existsByName(String name);
}
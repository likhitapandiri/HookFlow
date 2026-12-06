
package com.hookflow.security.repository;

import com.hookflow.security.entity.ApiKey;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ApiKeyRepository
        extends JpaRepository<ApiKey, UUID> {


    @EntityGraph(attributePaths = "tenant")
    Optional<ApiKey> findByKeyId(String keyId);

}

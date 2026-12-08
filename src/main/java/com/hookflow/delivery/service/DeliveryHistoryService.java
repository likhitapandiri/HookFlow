package com.hookflow.delivery.service;

import com.hookflow.delivery.dto.DeliveryAttemptResponse;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.delivery.repository.DeliveryRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class DeliveryHistoryService {

    private final DeliveryRepository deliveryRepository;
    private final DeliveryAttemptRepository attemptRepository;

    public DeliveryHistoryService(
            DeliveryRepository deliveryRepository,
            DeliveryAttemptRepository attemptRepository
    ) {
        this.deliveryRepository = deliveryRepository;
        this.attemptRepository = attemptRepository;
    }

    @Transactional(readOnly = true)
    public List<DeliveryAttemptResponse> getHistory(
            UUID deliveryId,
            UUID tenantId
    ) {

        boolean belongsToTenant =
                deliveryRepository.existsByIdAndEvent_TenantId(
                        deliveryId,
                        tenantId
                );

        if (!belongsToTenant) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Delivery not found"
            );
        }

        return attemptRepository
                .findHistoryForTenant(deliveryId, tenantId)
                .stream()
                .map(attempt -> new DeliveryAttemptResponse(
                        attempt.getId(),
                        attempt.getAttemptNumber(),
                        attempt.getStatus(),
                        attempt.getStartedAt(),
                        attempt.getCompletedAt(),
                        attempt.getResponseStatus(),
                        attempt.getResponseBody(),
                        attempt.getErrorMessage()
                ))
                .toList();
    }
}
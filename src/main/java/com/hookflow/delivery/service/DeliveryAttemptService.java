package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.AttemptContext;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.delivery.repository.DeliveryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class DeliveryAttemptService {

    private final DeliveryRepository deliveryRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final DeliveryRetryPolicy retryPolicy;
    private final TimeService timeService;

    public DeliveryAttemptService(
            DeliveryRepository deliveryRepository,
            DeliveryAttemptRepository attemptRepository,
            DeliveryRetryPolicy retryPolicy,
            TimeService timeService
    ) {
        this.deliveryRepository = deliveryRepository;
        this.attemptRepository = attemptRepository;
        this.retryPolicy = retryPolicy;
        this.timeService = timeService;
    }

    @Transactional
    public AttemptContext startAttempt(UUID deliveryId, UUID expectedLeaseToken) {
        Delivery delivery = getLockedDeliveryWithLease(deliveryId, expectedLeaseToken);

        Instant now = timeService.now();
        int attemptNumber = delivery.beginAttempt(now);

        DeliveryAttempt attempt = new DeliveryAttempt(
                UUID.randomUUID(),
                delivery,
                attemptNumber,
                now
        );

        attemptRepository.save(attempt);

        return new AttemptContext(
                attempt.getId(),
                attemptNumber
        );
    }

    @Transactional
    public void markSucceeded(
            UUID deliveryId,
            UUID attemptId,
            UUID expectedLeaseToken,
            int responseStatus,
            String responseBody
    ) {
        Delivery delivery = getLockedDeliveryWithLease(deliveryId, expectedLeaseToken);
        DeliveryAttempt attempt = getAttempt(attemptId);
        validateAttempt(delivery, attempt);

        Instant now = timeService.now();

        attempt.markSucceeded(
                responseStatus,
                responseBody,
                now
        );

        delivery.markDelivered(responseStatus, now);
    }

    @Transactional
    public void markFailed(
            UUID deliveryId,
            UUID attemptId,
            UUID expectedLeaseToken,
            Integer responseStatus,
            String responseBody,
            String errorMessage
    ) {
        markFailed(
                deliveryId,
                attemptId,
                expectedLeaseToken,
                responseStatus,
                responseBody,
                errorMessage,
                retryPolicy.isRetryable(responseStatus)
        );
    }

    @Transactional
    public void markFailed(
            UUID deliveryId,
            UUID attemptId,
            UUID expectedLeaseToken,
            Integer responseStatus,
            String responseBody,
            String errorMessage,
            boolean retryable
    ) {
        markFailed(
                deliveryId,
                attemptId,
                expectedLeaseToken,
                responseStatus,
                responseBody,
                errorMessage,
                retryable,
                null
        );
    }

    @Transactional
    public void markFailed(
            UUID deliveryId,
            UUID attemptId,
            UUID expectedLeaseToken,
            Integer responseStatus,
            String responseBody,
            String errorMessage,
            boolean retryable,
            String retryAfterHeader
    ) {
        Delivery delivery = getLockedDeliveryWithLease(deliveryId, expectedLeaseToken);
        DeliveryAttempt attempt = getAttempt(attemptId);
        validateAttempt(delivery, attempt);

        Instant now = timeService.now();

        attempt.markFailed(
                responseStatus,
                responseBody,
                errorMessage,
                now
        );

        boolean attemptsRemaining = delivery.getAttemptCount() < delivery.getMaxAttempts();

        if (retryable && attemptsRemaining) {
            Instant nextAttemptAt = retryPolicy.calculateNextAttemptAt(
                    attempt.getAttemptNumber(),
                    now,
                    retryAfterHeader
            );

            delivery.scheduleRetry(
                    responseStatus,
                    errorMessage,
                    nextAttemptAt
            );
        } else {
            delivery.markPermanentlyFailed(
                    responseStatus,
                    errorMessage,
                    now
            );
        }
    }

    private Delivery getLockedDeliveryWithLease(UUID deliveryId, UUID expectedLeaseToken) {
        Delivery delivery = deliveryRepository
                .findByIdForUpdate(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Delivery not found: " + deliveryId
                ));

        if (delivery.getStatus() != DeliveryStatus.PROCESSING) {
            throw new StaleDeliveryLeaseException(
                    "Delivery is not PROCESSING: " + deliveryId
            );
        }

        if (!delivery.hasActiveLease(expectedLeaseToken)) {
            throw new StaleDeliveryLeaseException(
                    "Delivery lease expired or owned by another worker: " + deliveryId
            );
        }

        return delivery;
    }

    private DeliveryAttempt getAttempt(UUID attemptId) {
        return attemptRepository
                .findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Delivery attempt not found: " + attemptId
                ));
    }

    private void validateAttempt(Delivery delivery, DeliveryAttempt attempt) {
        if (!attempt.getDelivery().getId().equals(delivery.getId())) {
            throw new IllegalArgumentException(
                    "Attempt does not belong to this delivery"
            );
        }

        if (attempt.getStatus() != DeliveryAttemptStatus.IN_PROGRESS) {
            throw new IllegalStateException(
                    "Attempt is not IN_PROGRESS"
            );
        }
    }
}

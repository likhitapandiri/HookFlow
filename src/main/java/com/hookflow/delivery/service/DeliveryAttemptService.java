
package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.AttemptContext;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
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
    public AttemptContext startAttempt(UUID deliveryId) {

        Delivery delivery = deliveryRepository
                .findByIdForUpdate(deliveryId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Delivery not found: " + deliveryId
                        )
                );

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
            int responseStatus,
            String responseBody
    ) {
        Delivery delivery = getLockedDelivery(deliveryId);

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
            Integer responseStatus,
            String responseBody,
            String errorMessage
    ) {
        Delivery delivery = getLockedDelivery(deliveryId);

        DeliveryAttempt attempt = getAttempt(attemptId);

        validateAttempt(delivery, attempt);

        Instant now = timeService.now();

        attempt.markFailed(
                responseStatus,
                responseBody,
                errorMessage,
                now
        );

        boolean retryable =
                retryPolicy.isRetryable(responseStatus);

        boolean attemptsRemaining =
                delivery.getAttemptCount() < delivery.getMaxAttempts();

        if (retryable && attemptsRemaining) {

            Instant nextAttemptAt =
                    retryPolicy.calculateNextAttemptAt(
                            attempt.getAttemptNumber(),
                            now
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

    private Delivery getLockedDelivery(UUID deliveryId) {
        return deliveryRepository
                .findByIdForUpdate(deliveryId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Delivery not found: " + deliveryId
                        )
                );
    }

    private DeliveryAttempt getAttempt(UUID attemptId) {
        return attemptRepository
                .findById(attemptId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Delivery attempt not found: " + attemptId
                        )
                );
    }

    private void validateAttempt(
            Delivery delivery,
            DeliveryAttempt attempt
    ) {
        if (!attempt.getDelivery().getId().equals(delivery.getId())) {
            throw new IllegalArgumentException(
                    "Attempt does not belong to this delivery"
            );
        }

        if (delivery.getStatus()
                != com.hookflow.delivery.entity.DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Delivery is not PROCESSING"
            );
        }

        if (attempt.getStatus()
                != com.hookflow.delivery.entity.DeliveryAttemptStatus.IN_PROGRESS) {
            throw new IllegalStateException(
                    "Attempt is not IN_PROGRESS"
            );
        }
    }
}

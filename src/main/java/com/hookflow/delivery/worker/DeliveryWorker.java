package com.hookflow.delivery.worker;

import com.hookflow.delivery.dto.AttemptContext;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.http.WebhookHttpClient;
import com.hookflow.delivery.http.WebhookHttpResult;
import com.hookflow.delivery.service.DeliveryAttemptService;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.service.DeliveryExecutionService;
import com.hookflow.delivery.service.StaleDeliveryLeaseException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
public class DeliveryWorker {

    private final DeliveryClaimService deliveryClaimService;
    private final DeliveryAttemptService deliveryAttemptService;
    private final DeliveryExecutionService deliveryExecutionService;
    private final WebhookHttpClient webhookHttpClient;

    private final int batchSize;
    private final boolean kafkaEnabled;

    public DeliveryWorker(
            DeliveryClaimService deliveryClaimService,
            DeliveryAttemptService deliveryAttemptService,
            DeliveryExecutionService deliveryExecutionService,
            WebhookHttpClient webhookHttpClient,
            int batchSize
    ) {
        this(
                deliveryClaimService,
                deliveryAttemptService,
                deliveryExecutionService,
                webhookHttpClient,
                batchSize,
                false
        );
    }

    @Autowired
    public DeliveryWorker(
            DeliveryClaimService deliveryClaimService,
            DeliveryAttemptService deliveryAttemptService,
            DeliveryExecutionService deliveryExecutionService,
            WebhookHttpClient webhookHttpClient,
            @Value("${hookflow.delivery.worker.batch-size:10}") int batchSize,
            @Value("${hookflow.kafka.enabled:true}") boolean kafkaEnabled
    ) {
        this.deliveryClaimService = deliveryClaimService;
        this.deliveryAttemptService = deliveryAttemptService;
        this.deliveryExecutionService = deliveryExecutionService;
        this.webhookHttpClient = webhookHttpClient;
        this.batchSize = batchSize;
        this.kafkaEnabled = kafkaEnabled;
    }

    @Scheduled(
            fixedDelayString =
                    "${hookflow.delivery.worker.fixed-delay:1000}"
    )
    public void processPendingDeliveries() {
        List<ClaimedDelivery> deliveries = kafkaEnabled
                ? deliveryClaimService.claimDueRetries(batchSize)
                : deliveryClaimService.claimPendingDeliveries(batchSize);

        for (ClaimedDelivery claimedDelivery : deliveries) {
            boolean shouldContinue = processDelivery(claimedDelivery);
            if (!shouldContinue) {
                break;
            }
        }
    }

    public boolean processDelivery(ClaimedDelivery claimedDelivery) {
        UUID deliveryId = claimedDelivery.deliveryId();
        UUID leaseToken = claimedDelivery.leaseToken();

        try {
            // Load Delivery with Event and WebhookEndpoint and verify lease.
            Delivery delivery = deliveryExecutionService.loadClaimedDelivery(
                    deliveryId,
                    leaseToken
            );

            // Create an attempt before making the HTTP request.
            AttemptContext attempt = deliveryAttemptService.startAttempt(
                    delivery.getId(),
                    leaseToken
            );

            WebhookHttpResult result;

            try {
                result = webhookHttpClient.send(
                        delivery.getEvent(),
                        delivery.getEndpoint(),
                        delivery.getId(),
                        attempt.attemptNumber()
                );
            } catch (InterruptedException exception) {
                deliveryAttemptService.markFailed(
                        delivery.getId(),
                        attempt.attemptId(),
                        leaseToken,
                        null,
                        null,
                        "HTTP request interrupted"
                );
                Thread.currentThread().interrupt();
                return false;
            } catch (IOException | RuntimeException exception) {
                deliveryAttemptService.markFailed(
                        delivery.getId(),
                        attempt.attemptId(),
                        leaseToken,
                        null,
                        null,
                        "HTTP request failed: "
                                + exception.getClass().getSimpleName()
                );
                return true;
            }

            if (result.isSuccessful()) {
                deliveryAttemptService.markSucceeded(
                        delivery.getId(),
                        attempt.attemptId(),
                        leaseToken,
                        result.statusCode(),
                        result.responseBody()
                );
            } else {
                deliveryAttemptService.markFailed(
                        delivery.getId(),
                        attempt.attemptId(),
                        leaseToken,
                        result.statusCode(),
                        result.responseBody(),
                        "Endpoint returned HTTP "
                                + result.statusCode()
                );
            }

            return true;
        } catch (StaleDeliveryLeaseException exception) {
            log.warn(
                    "Skipping delivery {} because lease {} is stale: {}",
                    deliveryId,
                    leaseToken,
                    exception.getMessage()
            );
            return true;
        }
    }
}

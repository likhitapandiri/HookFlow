package com.hookflow.delivery.worker;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.retry.RetryProperties;
import com.hookflow.delivery.service.DeliveryClaimService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Periodically claims deliveries whose persisted {@code next_attempt_at} has arrived
 * and dispatches them to {@link DeliveryWorker} without keeping worker threads asleep
 * between attempts.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryRetryScheduler {

    private final DeliveryClaimService deliveryClaimService;
    private final DeliveryWorker deliveryWorker;
    private final int batchSize;

    @Autowired
    public DeliveryRetryScheduler(
            DeliveryClaimService deliveryClaimService,
            DeliveryWorker deliveryWorker,
            RetryProperties retryProperties
    ) {
        this(
                deliveryClaimService,
                deliveryWorker,
                retryProperties == null ? 10 : retryProperties.schedulerBatchSize()
        );
    }

    public DeliveryRetryScheduler(
            DeliveryClaimService deliveryClaimService,
            DeliveryWorker deliveryWorker,
            int batchSize
    ) {
        this.deliveryClaimService = deliveryClaimService;
        this.deliveryWorker = deliveryWorker;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${hookflow.delivery.retry.scheduler-fixed-delay:1000}")
    public void pollAndProcessDueRetries() {
        processDueRetries();
    }

    public int processDueRetries() {
        List<ClaimedDelivery> dueRetries = deliveryClaimService.claimDueRetries(batchSize);
        int processed = 0;

        for (ClaimedDelivery claimedDelivery : dueRetries) {
            processed++;
            boolean shouldContinue = deliveryWorker.processDelivery(claimedDelivery);
            if (!shouldContinue) {
                log.debug("Stopping retry batch early after interruption on delivery {}", claimedDelivery.deliveryId());
                break;
            }
        }

        return processed;
    }
}

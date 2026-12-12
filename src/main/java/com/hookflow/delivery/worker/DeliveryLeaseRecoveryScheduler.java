package com.hookflow.delivery.worker;

import com.hookflow.delivery.service.DeliveryLeaseRecoveryService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically scans for expired delivery worker leases and recovers abandoned work.
 */
@Component
public class DeliveryLeaseRecoveryScheduler {

    private final DeliveryLeaseRecoveryService recoveryService;
    private final int batchSize;

    public DeliveryLeaseRecoveryScheduler(
            DeliveryLeaseRecoveryService recoveryService,
            @Value("${hookflow.delivery.recovery.batch-size:25}") int batchSize
    ) {
        this.recoveryService = recoveryService;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${hookflow.delivery.recovery.fixed-delay:5000}")
    public void recoverAbandonedDeliveries() {
        recoveryService.recoverExpiredLeases(batchSize);
    }
}

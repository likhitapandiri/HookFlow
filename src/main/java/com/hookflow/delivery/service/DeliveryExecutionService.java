package com.hookflow.delivery.service;

import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeliveryExecutionService {

    private final DeliveryRepository deliveryRepository;

    @Transactional(readOnly = true)
    public Delivery loadClaimedDelivery(UUID deliveryId, UUID expectedLeaseToken) {
        Delivery delivery = deliveryRepository
                .findByIdWithEventAndEndpoint(deliveryId)
                .orElseThrow(() -> new IllegalStateException(
                        "Claimed delivery does not exist"
                ));

        if (delivery.getStatus() != DeliveryStatus.PROCESSING) {
            throw new StaleDeliveryLeaseException(
                    "Delivery is no longer in PROCESSING state: " + deliveryId
            );
        }

        if (!delivery.hasActiveLease(expectedLeaseToken)) {
            throw new StaleDeliveryLeaseException(
                    "Delivery lease expired or claimed by another worker: " + deliveryId
            );
        }

        return delivery;
    }
}

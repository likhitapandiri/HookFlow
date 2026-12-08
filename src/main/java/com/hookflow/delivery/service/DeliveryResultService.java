
package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.repository.DeliveryRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeliveryResultService {

    private final DeliveryRepository deliveryRepository;
    private final TimeService timeService;

    @Transactional
    public void markDelivered(UUID deliveryId, int responseStatus) {

        Delivery delivery = getProcessingDelivery(deliveryId);

        delivery.markDelivered(responseStatus, timeService.now());
    }

    @Transactional
    public void markFailed(
            UUID deliveryId,
            Integer responseStatus,
            String error
    ) {

        Delivery delivery = getProcessingDelivery(deliveryId);

        delivery.markFailed(
                responseStatus,
                error,
                timeService.now()
        );
    }

    private Delivery getProcessingDelivery(UUID deliveryId) {

        Delivery delivery = deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalStateException(
                        "Delivery does not exist"
                ));

        if (delivery.getStatus() != DeliveryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Only PROCESSING deliveries can be completed"
            );
        }

        return delivery;
    }
}

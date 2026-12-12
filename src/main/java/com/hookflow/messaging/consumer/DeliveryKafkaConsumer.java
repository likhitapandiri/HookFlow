package com.hookflow.messaging.consumer;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Consumes delivery-ready instructions from Kafka, loads and claims the authoritative
 * delivery state from PostgreSQL, executes webhook delivery, and commits the Kafka offset
 * only after durable database completion.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryKafkaConsumer {

    private final DeliveryClaimService deliveryClaimService;
    private final DeliveryWorker deliveryWorker;

    @KafkaListener(
            topics = "${hookflow.kafka.topics.delivery-ready}",
            groupId = "${hookflow.kafka.consumer-group}",
            containerFactory = "deliveryKafkaListenerContainerFactory"
    )
    public void consume(DeliveryReadyMessage message, Acknowledgment acknowledgment) {
        if (message == null || message.deliveryId() == null) {
            log.warn("Ignoring invalid Kafka delivery message without deliveryId: {}", message);
            acknowledgment.acknowledge();
            return;
        }

        Optional<ClaimedDelivery> claimed =
                deliveryClaimService.claimPendingDeliveryById(message.deliveryId());

        if (claimed.isEmpty()) {
            log.debug(
                    "Skipping duplicate or non-eligible Kafka delivery {} (messageId={})",
                    message.deliveryId(),
                    message.messageId()
            );
            acknowledgment.acknowledge();
            return;
        }

        boolean completed = deliveryWorker.processDelivery(claimed.get());
        if (!completed) {
            throw new IllegalStateException(
                    "Delivery execution interrupted for delivery " + message.deliveryId()
            );
        }

        acknowledgment.acknowledge();
    }
}

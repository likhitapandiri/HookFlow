package com.hookflow.messaging.consumer;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Consumes delivery-ready instructions from Kafka under at-least-once semantics,
 * deduplicates using both {@link ProcessedMessageService} and atomic PostgreSQL
 * delivery claims, executes webhook delivery, and commits the Kafka offset only
 * after durable database completion.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hookflow.kafka.enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryKafkaConsumer {

    private final DeliveryClaimService deliveryClaimService;
    private final DeliveryWorker deliveryWorker;
    private final ProcessedMessageService processedMessageService;
    private final HookflowKafkaProperties kafkaProperties;

    @KafkaListener(
            topics = "${hookflow.kafka.topics.delivery-ready}",
            groupId = "${hookflow.kafka.consumer-group}",
            containerFactory = "deliveryKafkaListenerContainerFactory"
    )
    public void consume(
            DeliveryReadyMessage message,
            @Header(name = KafkaHeaders.RECEIVED_TOPIC, required = false) String topic,
            @Header(name = KafkaHeaders.RECEIVED_PARTITION, required = false) Integer partition,
            @Header(name = KafkaHeaders.OFFSET, required = false) Long offset,
            Acknowledgment acknowledgment
    ) {
        if (message == null || message.deliveryId() == null) {
            log.warn(
                    "Ignoring invalid Kafka delivery message without deliveryId (topic={}, partition={}, offset={}): {}",
                    topic,
                    partition,
                    offset,
                    message
            );
            acknowledgment.acknowledge();
            return;
        }

        if (message.messageId() != null
                && processedMessageService.isAlreadyProcessed(message.messageId())) {
            log.info(
                    "Skipping already-processed Kafka messageId={} for delivery={} (partition={}, offset={})",
                    message.messageId(),
                    message.deliveryId(),
                    partition,
                    offset
            );
            acknowledgment.acknowledge();
            return;
        }

        Optional<ClaimedDelivery> claimed =
                deliveryClaimService.claimPendingDeliveryById(message.deliveryId());

        if (claimed.isEmpty()) {
            log.debug(
                    "Skipping duplicate or non-eligible Kafka delivery {} (messageId={}, partition={}, offset={})",
                    message.deliveryId(),
                    message.messageId(),
                    partition,
                    offset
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

        if (message.messageId() != null) {
            String resolvedTopic = topic != null ? topic : kafkaProperties.topics().deliveryReady();
            processedMessageService.markProcessed(
                    message.messageId(),
                    message.deliveryId(),
                    kafkaProperties.consumerGroup(),
                    resolvedTopic,
                    partition,
                    offset
            );
        }

        acknowledgment.acknowledge();
    }
}

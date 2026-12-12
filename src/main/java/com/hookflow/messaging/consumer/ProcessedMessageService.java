package com.hookflow.messaging.consumer;

import com.hookflow.common.time.TimeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Tracks processed Kafka message IDs so duplicate deliveries (from redelivery,
 * consumer rebalance, or outbox re-publication) are safely detected and skipped.
 */
@Service
@RequiredArgsConstructor
public class ProcessedMessageService {

    @PersistenceContext
    private EntityManager entityManager;

    private final ProcessedKafkaMessageRepository repository;
    private final TimeService timeService;

    @Transactional(readOnly = true)
    public boolean isAlreadyProcessed(UUID messageId) {
        if (messageId == null) {
            return false;
        }
        return repository.existsById(messageId);
    }

    @Transactional
    public void markProcessed(
            UUID messageId,
            UUID deliveryId,
            String consumerGroup,
            String topic,
            Integer partitionId,
            Long offsetValue
    ) {
        if (messageId == null || deliveryId == null) {
            return;
        }

        entityManager.createNativeQuery("""
                INSERT INTO processed_kafka_messages (
                    message_id,
                    delivery_id,
                    consumer_group,
                    topic,
                    partition_id,
                    offset_value,
                    processed_at
                ) VALUES (
                    :messageId,
                    :deliveryId,
                    :consumerGroup,
                    :topic,
                    :partitionId,
                    :offsetValue,
                    :processedAt
                )
                ON CONFLICT (message_id) DO NOTHING
                """)
                .setParameter("messageId", messageId)
                .setParameter("deliveryId", deliveryId)
                .setParameter("consumerGroup", consumerGroup)
                .setParameter("topic", topic)
                .setParameter("partitionId", partitionId)
                .setParameter("offsetValue", offsetValue)
                .setParameter("processedAt", timeService.now())
                .executeUpdate();
    }
}

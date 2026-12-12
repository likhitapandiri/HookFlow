package com.hookflow.messaging.consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "processed_kafka_messages")
public class ProcessedKafkaMessage {

    @Id
    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(name = "delivery_id", nullable = false, updatable = false)
    private UUID deliveryId;

    @Column(name = "consumer_group", nullable = false, length = 120, updatable = false)
    private String consumerGroup;

    @Column(name = "topic", nullable = false, length = 200, updatable = false)
    private String topic;

    @Column(name = "partition_id", updatable = false)
    private Integer partitionId;

    @Column(name = "offset_value", updatable = false)
    private Long offsetValue;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    protected ProcessedKafkaMessage() {
        // Required by JPA
    }

    public ProcessedKafkaMessage(
            UUID messageId,
            UUID deliveryId,
            String consumerGroup,
            String topic,
            Integer partitionId,
            Long offsetValue,
            Instant processedAt
    ) {
        this.messageId = messageId;
        this.deliveryId = deliveryId;
        this.consumerGroup = consumerGroup;
        this.topic = topic;
        this.partitionId = partitionId;
        this.offsetValue = offsetValue;
        this.processedAt = processedAt;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public String getTopic() {
        return topic;
    }

    public Integer getPartitionId() {
        return partitionId;
    }

    public Long getOffsetValue() {
        return offsetValue;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}

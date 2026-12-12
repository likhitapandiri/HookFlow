package com.hookflow.messaging.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed Kafka topology, producer, and consumer-group settings.
 */
@Validated
@ConfigurationProperties(prefix = "hookflow.kafka")
public record HookflowKafkaProperties(
        boolean enabled,
        @NotBlank String bootstrapServers,
        @NotBlank String consumerGroup,
        @Valid @NotNull Topics topics,
        @Min(1) int deliveryReadyPartitions,
        @Min(1) short deliveryReadyReplicationFactor,
        @Min(1) int maxPollRecords,
        @Min(1000) int maxPollIntervalMs,
        @Min(1) int consumerConcurrency,
        @Min(1) int sendTimeoutSeconds,
        @Min(0) long consumerRetryBackoffMs,
        @Min(0) long consumerMaxRetries,
        @NotNull MessageKeyStrategy messageKeyStrategy
) {

    public record Topics(
            @NotBlank String deliveryReady
    ) {}

    public enum MessageKeyStrategy {
        DELIVERY_ID,
        TENANT_ID,
        ENDPOINT_ID
    }
}

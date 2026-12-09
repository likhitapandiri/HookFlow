package com.hookflow.outbox.worker;

import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import com.hookflow.outbox.service.OutboxClaimService;
import com.hookflow.outbox.service.OutboxMessageTransport;
import com.hookflow.outbox.service.OutboxResultService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Periodically claims pending outbox records in short transactions, publishes them
 * outside any database transaction, and updates their publishing status.
 */
@Slf4j
@Component
public class OutboxPublisher {

    private final OutboxClaimService outboxClaimService;
    private final OutboxMessageTransport outboxMessageTransport;
    private final OutboxResultService outboxResultService;
    private final int batchSize;

    public OutboxPublisher(
            OutboxClaimService outboxClaimService,
            OutboxMessageTransport outboxMessageTransport,
            OutboxResultService outboxResultService,
            @Value("${hookflow.outbox.publisher.batch-size:50}") int batchSize
    ) {
        this.outboxClaimService = outboxClaimService;
        this.outboxMessageTransport = outboxMessageTransport;
        this.outboxResultService = outboxResultService;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${hookflow.outbox.publisher.fixed-delay:1000}")
    public void publishPendingEvents() {
        List<ClaimedOutboxEvent> claimedEvents =
                outboxClaimService.claimPendingOutboxEvents(batchSize);

        for (ClaimedOutboxEvent event : claimedEvents) {
            try {
                outboxMessageTransport.publish(event);
                outboxResultService.markPublished(event.id(), event.leaseToken());
            } catch (RuntimeException exception) {
                log.warn(
                        "Failed to publish outbox event {} (attempt {}): {}",
                        event.id(),
                        event.publishAttempts(),
                        exception.getMessage()
                );
                String error = exception.getMessage() != null
                        ? exception.getClass().getSimpleName() + ": " + exception.getMessage()
                        : exception.getClass().getSimpleName();
                outboxResultService.recordFailure(
                        event.id(),
                        event.leaseToken(),
                        event.publishAttempts(),
                        error
                );
            }
        }
    }
}

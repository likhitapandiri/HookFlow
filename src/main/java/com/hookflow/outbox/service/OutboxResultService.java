package com.hookflow.outbox.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.outbox.entity.OutboxEvent;
import com.hookflow.outbox.entity.OutboxStatus;
import com.hookflow.outbox.repository.OutboxEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
public class OutboxResultService {

    private final OutboxEventRepository outboxEventRepository;
    private final TimeService timeService;
    private final long baseRetryDelaySeconds;
    private final long maxRetryDelaySeconds;

    public OutboxResultService(
            OutboxEventRepository outboxEventRepository,
            TimeService timeService,
            @Value("${hookflow.outbox.publisher.base-retry-delay-seconds:5}") long baseRetryDelaySeconds,
            @Value("${hookflow.outbox.publisher.max-retry-delay-seconds:300}") long maxRetryDelaySeconds
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.timeService = timeService;
        this.baseRetryDelaySeconds = baseRetryDelaySeconds;
        this.maxRetryDelaySeconds = maxRetryDelaySeconds;
    }

    @Transactional
    public void markPublished(UUID outboxEventId, UUID leaseToken) {
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(outboxEventId)
                .orElse(null);

        if (event == null || event.getStatus() != OutboxStatus.PENDING) {
            return;
        }
        if (event.getLeaseToken() != null && !event.getLeaseToken().equals(leaseToken)) {
            log.warn(
                    "Skipping markPublished for outbox event {} due to stale lease token",
                    outboxEventId
            );
            return;
        }

        event.markPublished(leaseToken, timeService.now());
    }

    @Transactional
    public void recordFailure(
            UUID outboxEventId,
            UUID leaseToken,
            int attemptNumber,
            String errorMessage
    ) {
        OutboxEvent event = outboxEventRepository.findByIdForUpdate(outboxEventId)
                .orElse(null);

        if (event == null || event.getStatus() != OutboxStatus.PENDING) {
            return;
        }
        if (event.getLeaseToken() != null && !event.getLeaseToken().equals(leaseToken)) {
            log.warn(
                    "Skipping recordFailure for outbox event {} due to stale lease token",
                    outboxEventId
            );
            return;
        }

        Instant nextAttemptAt = calculateNextAttemptAt(attemptNumber, timeService.now());
        event.recordPublishFailure(leaseToken, errorMessage, nextAttemptAt);
    }

    public Instant calculateNextAttemptAt(int attemptNumber, Instant now) {
        int exponent = Math.min(Math.max(attemptNumber - 1, 0), 10);
        long delay = Math.min(baseRetryDelaySeconds * (1L << exponent), maxRetryDelaySeconds);
        return now.plusSeconds(delay);
    }
}

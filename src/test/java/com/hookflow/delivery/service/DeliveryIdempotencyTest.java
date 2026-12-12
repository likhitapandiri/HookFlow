package com.hookflow.delivery.service;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.http.WebhookHttpClient;
import com.hookflow.delivery.http.WebhookHttpConfiguration;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.consumer.DeliveryKafkaConsumer;
import com.hookflow.messaging.consumer.ProcessedMessageService;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import com.hookflow.support.MockWebhookReceiver;
import com.hookflow.tenant.entity.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Module 4.4 tests verifying internal delivery idempotency (single claim, terminal
 * state protection, consistent attempt numbers) and external receiver deduplication
 * using stable {@code X-HookFlow-Delivery-Id} headers.
 */
class DeliveryIdempotencyTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WebhookHttpClient webhookHttpClient = new WebhookHttpClient(
            new WebhookHttpConfiguration().webhookJavaHttpClient(Duration.ofSeconds(2)),
            objectMapper
    );

    @Test
    void completedAndFailedDeliveriesCannotBeResetOrReclaimed() {
        Instant now = Instant.parse("2026-12-12T14:00:00Z");
        Delivery delivered = sampleDelivery("https://example.com/hook", now);
        delivered.claimWithLease(UUID.randomUUID(), "w1", now, now.plusSeconds(45));
        delivered.beginAttempt(now);
        delivered.markDelivered(200, now.plusSeconds(1));

        assertThat(delivered.isTerminal()).isTrue();
        assertThatThrownBy(() -> delivered.claimWithLease(UUID.randomUUID(), "w2", now, now.plusSeconds(45)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Terminal delivery state");
        assertThatThrownBy(() -> delivered.recoverExpiredLease(now, now.plusSeconds(5), "reset"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> delivered.beginAttempt(now))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> delivered.scheduleRetry(500, "err", now.plusSeconds(5)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> delivered.markPermanentlyFailed(500, "err", now))
                .isInstanceOf(IllegalStateException.class);

        Delivery failed = sampleDelivery("https://example.com/hook", now);
        failed.claimWithLease(UUID.randomUUID(), "w1", now, now.plusSeconds(45));
        failed.beginAttempt(now);
        failed.markPermanentlyFailed(400, "bad request", now.plusSeconds(1));

        assertThat(failed.isTerminal()).isTrue();
        assertThatThrownBy(() -> failed.claimWithLease(UUID.randomUUID(), "w2", now, now.plusSeconds(45)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void attemptNumbersStaySequentialAndReceiverDeduplicatesUsingDeliveryIdHeader() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            // Attempt 1 drops connection after reaching receiver; Attempt 2 returns 200
            receiver.enqueueConnectionFailure();
            receiver.enqueueStatus(200, "{\"ok\":true}");

            Instant now = Instant.parse("2026-12-12T14:00:00Z");
            TimeService timeService = new TimeService(Clock.fixed(now, ZoneOffset.UTC));
            Delivery delivery = sampleDelivery(receiver.webhookUrl("/pay"), now);

            Map<UUID, DeliveryAttempt> attemptsById = new ConcurrentHashMap<>();
            DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
            DeliveryAttemptRepository attemptRepo = mock(DeliveryAttemptRepository.class);
            when(deliveryRepo.findByIdWithEventAndEndpoint(delivery.getId())).thenReturn(Optional.of(delivery));
            when(deliveryRepo.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
            when(attemptRepo.save(any(DeliveryAttempt.class))).thenAnswer(inv -> {
                DeliveryAttempt attempt = inv.getArgument(0);
                attemptsById.put(attempt.getId(), attempt);
                return attempt;
            });
            when(attemptRepo.findById(any(UUID.class)))
                    .thenAnswer(inv -> Optional.ofNullable(attemptsById.get(inv.getArgument(0))));

            DeliveryWorker worker = new DeliveryWorker(
                    mock(DeliveryClaimService.class),
                    new DeliveryAttemptService(deliveryRepo, attemptRepo, new DeliveryRetryPolicy(), timeService),
                    new DeliveryExecutionService(deliveryRepo),
                    webhookHttpClient,
                    10,
                    true
            );

            // Attempt 1
            UUID lease1 = UUID.randomUUID();
            delivery.claimWithLease(lease1, "w1", now, now.plusSeconds(45));
            worker.processDelivery(toClaimed(delivery, lease1));
            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
            assertThat(delivery.getAttemptCount()).isEqualTo(1);

            // Attempt 2
            UUID lease2 = UUID.randomUUID();
            delivery.claimWithLease(lease2, "w1", now.plusSeconds(5), now.plusSeconds(50));
            worker.processDelivery(toClaimed(delivery, lease2));
            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
            assertThat(delivery.getAttemptCount()).isEqualTo(2);

            // Receiver saw 2 HTTP attempts with identical X-HookFlow-Delivery-Id
            assertThat(receiver.recordedRequests()).hasSize(2);
            var req1 = receiver.recordedRequests().get(0);
            var req2 = receiver.recordedRequests().get(1);
            assertThat(req1.firstHeader("X-HookFlow-Delivery-Id")).isEqualTo(delivery.getId().toString());
            assertThat(req2.firstHeader("X-HookFlow-Delivery-Id")).isEqualTo(delivery.getId().toString());
            assertThat(req1.firstHeader("X-HookFlow-Attempt")).isEqualTo("1");
            assertThat(req2.firstHeader("X-HookFlow-Attempt")).isEqualTo("2");

            // External receiver-side deduplication by X-HookFlow-Delivery-Id executes business logic once
            Set<String> processedExternalDeliveries = new HashSet<>();
            AtomicInteger businessSideEffects = new AtomicInteger();
            for (var req : receiver.recordedRequests()) {
                if (processedExternalDeliveries.add(req.firstHeader("X-HookFlow-Delivery-Id"))) {
                    businessSideEffects.incrementAndGet();
                }
            }
            assertThat(businessSideEffects.get()).isEqualTo(1);
        }
    }

    @Test
    void concurrentWorkersReceivingDuplicateMessagesExecuteOnlyOnce() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"ok\":true}");

            Instant now = Instant.parse("2026-12-12T14:00:00Z");
            TimeService timeService = new TimeService(Clock.fixed(now, ZoneOffset.UTC));
            Delivery delivery = sampleDelivery(receiver.webhookUrl("/hook"), now);

            Map<UUID, DeliveryAttempt> attemptsById = new ConcurrentHashMap<>();
            DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
            DeliveryAttemptRepository attemptRepo = mock(DeliveryAttemptRepository.class);
            when(deliveryRepo.findByIdWithEventAndEndpoint(delivery.getId())).thenReturn(Optional.of(delivery));
            when(deliveryRepo.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
            when(attemptRepo.save(any(DeliveryAttempt.class))).thenAnswer(inv -> {
                DeliveryAttempt attempt = inv.getArgument(0);
                attemptsById.put(attempt.getId(), attempt);
                return attempt;
            });
            when(attemptRepo.findById(any(UUID.class)))
                    .thenAnswer(inv -> Optional.ofNullable(attemptsById.get(inv.getArgument(0))));

            Object dbRowLock = new Object();
            DeliveryClaimService atomicClaimStub = mock(DeliveryClaimService.class);
            when(atomicClaimStub.claimPendingDeliveryById(delivery.getId())).thenAnswer(inv -> {
                synchronized (dbRowLock) {
                    if (delivery.getStatus() != DeliveryStatus.PENDING) {
                        return Optional.empty();
                    }
                    UUID lease = UUID.randomUUID();
                    delivery.claimWithLease(lease, Thread.currentThread().getName(), now, now.plusSeconds(45));
                    return Optional.of(toClaimed(delivery, lease));
                }
            });

            DeliveryWorker worker = new DeliveryWorker(
                    atomicClaimStub,
                    new DeliveryAttemptService(deliveryRepo, attemptRepo, new DeliveryRetryPolicy(), timeService),
                    new DeliveryExecutionService(deliveryRepo),
                    webhookHttpClient,
                    10,
                    true
            );
            ProcessedMessageService processedMessageService = mock(ProcessedMessageService.class);
            DeliveryKafkaConsumer consumer = new DeliveryKafkaConsumer(
                    atomicClaimStub,
                    worker,
                    processedMessageService,
                    new HookflowKafkaProperties(
                            true,
                            "localhost:9092",
                            "hookflow-delivery-workers",
                            new HookflowKafkaProperties.Topics("hookflow.delivery.ready"),
                            3,
                            (short) 1,
                            10,
                            300000,
                            3,
                            5,
                            1000L,
                            2L,
                            HookflowKafkaProperties.MessageKeyStrategy.DELIVERY_ID
                    )
            );
            Acknowledgment ack = mock(Acknowledgment.class);

            int workers = 4;
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            CountDownLatch ready = new CountDownLatch(workers);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int i = 0; i < workers; i++) {
                    DeliveryReadyMessage msg = new DeliveryReadyMessage(
                            UUID.randomUUID(),
                            delivery.getId(),
                            delivery.getEvent().getId(),
                            delivery.getEvent().getTenantId(),
                            "payment.success"
                    );
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        start.await();
                        consumer.consume(msg, "hookflow.delivery.ready", 0, 1L, ack);
                        return null;
                    }));
                }

                ready.await();
                start.countDown();
                for (Future<?> f : futures) {
                    f.get();
                }

                assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
                assertThat(delivery.getAttemptCount()).isEqualTo(1);
                assertThat(receiver.recordedRequests()).hasSize(1);
                verify(ack, times(workers)).acknowledge();
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private Delivery sampleDelivery(String url, Instant now) {
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, url, "Mock", 3000, "enc", now);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("paymentId", "PAY-IDEMP"),
                EventStatus.ACCEPTED,
                now
        );
        return new Delivery(UUID.randomUUID(), event, endpoint, now);
    }

    private ClaimedDelivery toClaimed(Delivery delivery, UUID leaseToken) {
        return new ClaimedDelivery(
                delivery.getId(),
                delivery.getEvent().getId(),
                delivery.getEvent().getEventType(),
                delivery.getEvent().getPayload(),
                delivery.getEvent().getCreatedAt(),
                UUID.randomUUID(),
                delivery.getEndpoint().getUrl(),
                delivery.getEndpoint().getTimeoutMs(),
                leaseToken
        );
    }
}

package com.hookflow.recovery;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.entity.DeliveryAttempt;
import com.hookflow.delivery.entity.DeliveryAttemptStatus;
import com.hookflow.delivery.entity.DeliveryStatus;
import com.hookflow.delivery.http.WebhookHttpClient;
import com.hookflow.delivery.http.WebhookHttpConfiguration;
import com.hookflow.delivery.repository.DeliveryAttemptRepository;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.delivery.service.DeliveryAttemptService;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.service.DeliveryExecutionService;
import com.hookflow.delivery.service.DeliveryLeaseRecoveryService;
import com.hookflow.delivery.service.DeliveryRetryPolicy;
import com.hookflow.delivery.worker.DeliveryWorker;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.messaging.config.HookflowKafkaProperties;
import com.hookflow.messaging.consumer.DeliveryKafkaConsumer;
import com.hookflow.messaging.consumer.ProcessedMessageService;
import com.hookflow.messaging.dto.DeliveryReadyMessage;
import com.hookflow.outbox.dto.ClaimedOutboxEvent;
import com.hookflow.outbox.entity.OutboxEvent;
import com.hookflow.outbox.entity.OutboxStatus;
import com.hookflow.outbox.repository.OutboxEventRepository;
import com.hookflow.outbox.service.OutboxClaimService;
import com.hookflow.outbox.service.OutboxMessageTransport;
import com.hookflow.outbox.service.OutboxResultService;
import com.hookflow.outbox.worker.OutboxPublisher;
import com.hookflow.support.MockWebhookReceiver;
import com.hookflow.tenant.entity.Tenant;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Module 3.6 simulations verifying all 6 Phase 3 failure recovery scenarios
 * against HookFlow's real Outbox, Consumer, Worker, and Lease Recovery services.
 */
class FailureRecoverySimulationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WebhookHttpClient webhookHttpClient = new WebhookHttpClient(
            new WebhookHttpConfiguration().webhookJavaHttpClient(Duration.ofSeconds(2)),
            objectMapper
    );

    @Test
    void recoversWhenKafkaBecomesUnavailableAndLaterReturns() {
        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-12T10:00:00Z"));
        TimeService timeService = mock(TimeService.class);
        when(timeService.now()).thenAnswer(inv -> clockRef.get());

        UUID deliveryId = UUID.randomUUID();
        OutboxEvent outbox = new OutboxEvent(
                UUID.randomUUID(),
                deliveryId,
                "delivery.ready",
                objectMapper.createObjectNode().put("deliveryId", deliveryId.toString()),
                clockRef.get()
        );

        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        when(outboxRepo.findByIdForUpdate(outbox.getId())).thenReturn(Optional.of(outbox));

        OutboxResultService resultService = new OutboxResultService(outboxRepo, timeService, 5, 300);
        OutboxClaimService claimService = mock(OutboxClaimService.class);

        AtomicBoolean kafkaAvailable = new AtomicBoolean(false);
        List<UUID> kafkaMessages = new ArrayList<>();
        OutboxMessageTransport transport = claimed -> {
            if (!kafkaAvailable.get()) {
                throw new IllegalStateException("Kafka broker unreachable");
            }
            kafkaMessages.add(claimed.deliveryId());
        };

        OutboxPublisher publisher = new OutboxPublisher(claimService, transport, resultService, 50);

        // Attempt 1: Kafka is down
        UUID lease1 = UUID.randomUUID();
        outbox.claimForPublish(lease1, clockRef.get(), clockRef.get().plusSeconds(30));
        when(claimService.claimPendingOutboxEvents(50)).thenReturn(List.of(toClaimedOutbox(outbox)));

        publisher.publishPendingEvents();

        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outbox.getLastError()).contains("Kafka broker unreachable");
        assertThat(outbox.getNextAttemptAt()).isEqualTo(clockRef.get().plusSeconds(5));
        assertThat(kafkaMessages).isEmpty();

        // Attempt 2: Kafka recovers after 5s backoff
        clockRef.set(clockRef.get().plusSeconds(5));
        kafkaAvailable.set(true);
        UUID lease2 = UUID.randomUUID();
        outbox.claimForPublish(lease2, clockRef.get(), clockRef.get().plusSeconds(30));
        when(claimService.claimPendingOutboxEvents(50)).thenReturn(List.of(toClaimedOutbox(outbox)));

        publisher.publishPendingEvents();

        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(outbox.getLastError()).isNull();
        assertThat(kafkaMessages).containsExactly(deliveryId);
    }

    @Test
    void recoversPendingOutboxAndAbandonedDeliveryAfterApplicationRestart() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"recovered\":true}");

            Instant crashTime = Instant.parse("2026-12-12T10:00:00Z");
            Instant restartTime = crashTime.plusSeconds(60);

            TimeService timeService = mock(TimeService.class);
            when(timeService.now()).thenReturn(restartTime);

            // Simulate persisted DB state surviving an app restart:
            // OutboxEvent whose pre-crash lease expired before markPublished could run
            Delivery delivery = sampleDelivery(receiver.webhookUrl("/hook"), crashTime);
            OutboxEvent outbox = new OutboxEvent(
                    UUID.randomUUID(),
                    delivery.getId(),
                    "delivery.ready",
                    objectMapper.createObjectNode().put("deliveryId", delivery.getId().toString()),
                    crashTime
            );
            outbox.claimForPublish(UUID.randomUUID(), crashTime, crashTime.plusSeconds(30));

            OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
            when(outboxRepo.findByIdForUpdate(outbox.getId())).thenReturn(Optional.of(outbox));
            OutboxResultService outboxResultService = new OutboxResultService(outboxRepo, timeService, 5, 300);

            // After restart: Outbox reclaims expired outbox lease -> publishes -> marks PUBLISHED
            UUID newOutboxLease = UUID.randomUUID();
            outbox.claimForPublish(newOutboxLease, restartTime, restartTime.plusSeconds(30));
            OutboxClaimService claimService = mock(OutboxClaimService.class);
            when(claimService.claimPendingOutboxEvents(50)).thenReturn(List.of(toClaimedOutbox(outbox)));

            List<DeliveryReadyMessage> brokerQueue = new ArrayList<>();
            OutboxMessageTransport transport = claimed -> brokerQueue.add(new DeliveryReadyMessage(
                    claimed.id(),
                    claimed.deliveryId(),
                    delivery.getEvent().getId(),
                    delivery.getEvent().getTenantId(),
                    delivery.getEvent().getEventType()
            ));

            OutboxPublisher restartedPublisher = new OutboxPublisher(claimService, transport, outboxResultService, 50);
            restartedPublisher.publishPendingEvents();

            assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
            assertThat(brokerQueue).hasSize(1);

            // Consumer delivers after restart
            DeliveryAttemptRepository attemptRepo = mock(DeliveryAttemptRepository.class);
            DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
            when(deliveryRepo.findByIdWithEventAndEndpoint(delivery.getId())).thenReturn(Optional.of(delivery));
            when(deliveryRepo.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
            AtomicReference<DeliveryAttempt> savedAttempt = new AtomicReference<>();
            when(attemptRepo.save(any(DeliveryAttempt.class))).thenAnswer(inv -> {
                DeliveryAttempt attempt = inv.getArgument(0);
                savedAttempt.set(attempt);
                return attempt;
            });
            when(attemptRepo.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(savedAttempt.get()));

            UUID workerLease = UUID.randomUUID();
            delivery.claimWithLease(workerLease, "restarted-worker", restartTime, restartTime.plusSeconds(45));
            DeliveryClaimService deliveryClaimService = mock(DeliveryClaimService.class);
            when(deliveryClaimService.claimPendingDeliveryById(delivery.getId()))
                    .thenReturn(Optional.of(toClaimedDelivery(delivery, workerLease)));

            DeliveryWorker worker = new DeliveryWorker(
                    deliveryClaimService,
                    new DeliveryAttemptService(deliveryRepo, attemptRepo, new DeliveryRetryPolicy(), timeService),
                    new DeliveryExecutionService(deliveryRepo),
                    webhookHttpClient,
                    10,
                    true
            );
            DeliveryKafkaConsumer consumer = new DeliveryKafkaConsumer(
                    deliveryClaimService,
                    worker,
                    mock(ProcessedMessageService.class),
                    defaultKafkaProps()
            );
            Acknowledgment ack = mock(Acknowledgment.class);

            consumer.consume(brokerQueue.get(0), "hookflow.delivery.ready", 0, 1L, ack);

            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
            assertThat(receiver.recordedRequests()).hasSize(1);
            verify(ack).acknowledge();
        }
    }

    @Test
    void handlesPublisherCrashAfterKafkaSendViaDuplicateSafeConsumerClaim() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"ok\":true}");

            Instant t0 = Instant.parse("2026-12-12T10:00:00Z");
            TimeService timeService = mock(TimeService.class);
            when(timeService.now()).thenReturn(t0);

            Delivery delivery = sampleDelivery(receiver.webhookUrl("/hook"), t0);
            DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
            DeliveryAttemptRepository attemptRepo = mock(DeliveryAttemptRepository.class);
            when(deliveryRepo.findByIdWithEventAndEndpoint(delivery.getId())).thenReturn(Optional.of(delivery));
            when(deliveryRepo.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));

            AtomicReference<DeliveryAttempt> savedAttempt = new AtomicReference<>();
            when(attemptRepo.save(any(DeliveryAttempt.class))).thenAnswer(inv -> {
                DeliveryAttempt attempt = inv.getArgument(0);
                savedAttempt.set(attempt);
                return attempt;
            });
            when(attemptRepo.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(savedAttempt.get()));

            // Publisher crashed after sending message 1 -> republished message 2 for the same deliveryId
            DeliveryReadyMessage msg1 = new DeliveryReadyMessage(
                    UUID.randomUUID(), delivery.getId(), delivery.getEvent().getId(), delivery.getEvent().getTenantId(), "payment.success");
            DeliveryReadyMessage msg2 = new DeliveryReadyMessage(
                    UUID.randomUUID(), delivery.getId(), delivery.getEvent().getId(), delivery.getEvent().getTenantId(), "payment.success");

            UUID lease = UUID.randomUUID();
            DeliveryClaimService claimService = mock(DeliveryClaimService.class);
            when(claimService.claimPendingDeliveryById(delivery.getId())).thenAnswer(inv -> {
                if (delivery.getStatus() == DeliveryStatus.PENDING) {
                    delivery.claimWithLease(lease, "consumer-1", t0, t0.plusSeconds(45));
                    return Optional.of(toClaimedDelivery(delivery, lease));
                }
                return Optional.empty();
            });

            DeliveryWorker worker = new DeliveryWorker(
                    claimService,
                    new DeliveryAttemptService(deliveryRepo, attemptRepo, new DeliveryRetryPolicy(), timeService),
                    new DeliveryExecutionService(deliveryRepo),
                    webhookHttpClient,
                    10,
                    true
            );
            DeliveryKafkaConsumer consumer = new DeliveryKafkaConsumer(
                    claimService,
                    worker,
                    mock(ProcessedMessageService.class),
                    defaultKafkaProps()
            );
            Acknowledgment ack = mock(Acknowledgment.class);

            consumer.consume(msg1, "hookflow.delivery.ready", 0, 1L, ack);
            consumer.consume(msg2, "hookflow.delivery.ready", 0, 2L, ack);

            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
            assertThat(receiver.recordedRequests()).hasSize(1);
            verify(ack, times(2)).acknowledge();
        }
    }

    @Test
    void doesNotAcknowledgeOffsetOnConsumerCrashBeforeCompletion() {
        UUID deliveryId = UUID.randomUUID();
        DeliveryClaimService claimService = mock(DeliveryClaimService.class);
        DeliveryWorker worker = mock(DeliveryWorker.class);
        Acknowledgment ack = mock(Acknowledgment.class);

        ClaimedDelivery claimed = new ClaimedDelivery(
                deliveryId,
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                Instant.now(),
                UUID.randomUUID(),
                "https://example.com/hook",
                5000,
                UUID.randomUUID()
        );
        when(claimService.claimPendingDeliveryById(deliveryId)).thenReturn(Optional.of(claimed));
        when(worker.processDelivery(claimed)).thenThrow(new IllegalStateException("Consumer crashed mid-processing"));

        DeliveryKafkaConsumer consumer = new DeliveryKafkaConsumer(
                claimService,
                worker,
                mock(ProcessedMessageService.class),
                defaultKafkaProps()
        );
        DeliveryReadyMessage message = new DeliveryReadyMessage(
                UUID.randomUUID(), deliveryId, claimed.eventId(), UUID.randomUUID(), "payment.success");

        assertThatThrownBy(() -> consumer.consume(message, "hookflow.delivery.ready", 0, 3L, ack))
                .isInstanceOf(IllegalStateException.class);

        verify(ack, times(0)).acknowledge();
    }

    @Test
    @SuppressWarnings("unchecked")
    void recoversFromWorkerCrashMidHttpAndCompletesOnNextAttempt() throws Exception {
        try (MockWebhookReceiver receiver = new MockWebhookReceiver()) {
            receiver.enqueueStatus(200, "{\"ok\":true}");

            Instant t0 = Instant.parse("2026-12-12T10:00:00Z");
            Instant recoveryTime = t0.plusSeconds(50);
            Instant retryTime = recoveryTime.plusSeconds(5);

            AtomicReference<Instant> clockRef = new AtomicReference<>(t0);
            TimeService timeService = mock(TimeService.class);
            when(timeService.now()).thenAnswer(inv -> clockRef.get());

            Delivery delivery = sampleDelivery(receiver.webhookUrl("/hook"), t0);
            UUID crashedWorkerLease = UUID.randomUUID();
            delivery.claimWithLease(crashedWorkerLease, "dead-worker", t0, t0.plusSeconds(45));
            delivery.beginAttempt(t0);
            DeliveryAttempt crashedAttempt = new DeliveryAttempt(UUID.randomUUID(), delivery, 1, t0);

            // Worker 1 crashed after starting attempt 1 -> lease expires -> recovery runs
            clockRef.set(recoveryTime);

            EntityManager em = mock(EntityManager.class);
            Query nativeQuery = mock(Query.class);
            when(em.createNativeQuery(anyString())).thenReturn(nativeQuery);
            when(nativeQuery.setParameter(anyString(), any())).thenReturn(nativeQuery);
            when(nativeQuery.getResultList()).thenReturn(List.of(delivery.getId()));

            TypedQuery<Delivery> typedQuery = mock(TypedQuery.class);
            when(em.createQuery(anyString(), eq(Delivery.class))).thenReturn(typedQuery);
            when(typedQuery.setParameter(anyString(), any())).thenReturn(typedQuery);
            when(typedQuery.getResultList()).thenReturn(List.of(delivery));

            DeliveryAttemptRepository attemptRepo = mock(DeliveryAttemptRepository.class);
            when(attemptRepo.findByDelivery_IdAndStatus(delivery.getId(), DeliveryAttemptStatus.IN_PROGRESS))
                    .thenReturn(List.of(crashedAttempt));

            DeliveryLeaseRecoveryService recoveryService =
                    new DeliveryLeaseRecoveryService(attemptRepo, new DeliveryRetryPolicy(), timeService);
            ReflectionTestUtils.setField(recoveryService, "entityManager", em);

            int recovered = recoveryService.recoverExpiredLeases(25);

            assertThat(recovered).isEqualTo(1);
            assertThat(crashedAttempt.getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PENDING);
            assertThat(delivery.getNextAttemptAt()).isEqualTo(recoveryTime.plusSeconds(5));

            // Surviving Worker 2 claims recovered delivery at retryTime and delivers HTTP 200
            clockRef.set(retryTime);
            UUID survivingLease = UUID.randomUUID();
            delivery.claimWithLease(survivingLease, "worker-2", retryTime, retryTime.plusSeconds(45));

            DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
            when(deliveryRepo.findByIdWithEventAndEndpoint(delivery.getId())).thenReturn(Optional.of(delivery));
            when(deliveryRepo.findByIdForUpdate(delivery.getId())).thenReturn(Optional.of(delivery));
            AtomicReference<DeliveryAttempt> attempt2Ref = new AtomicReference<>();
            when(attemptRepo.save(any(DeliveryAttempt.class))).thenAnswer(inv -> {
                DeliveryAttempt attempt = inv.getArgument(0);
                attempt2Ref.set(attempt);
                return attempt;
            });
            when(attemptRepo.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(attempt2Ref.get()));

            DeliveryWorker survivingWorker = new DeliveryWorker(
                    mock(DeliveryClaimService.class),
                    new DeliveryAttemptService(deliveryRepo, attemptRepo, new DeliveryRetryPolicy(), timeService),
                    new DeliveryExecutionService(deliveryRepo),
                    webhookHttpClient,
                    10,
                    true
            );

            // First confirm stale dead-worker cannot touch the delivery anymore
            survivingWorker.processDelivery(toClaimedDelivery(delivery, crashedWorkerLease));
            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.PROCESSING);

            // Surviving worker executes attempt 2 and succeeds
            survivingWorker.processDelivery(toClaimedDelivery(delivery, survivingLease));
            assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.DELIVERED);
            assertThat(delivery.getAttemptCount()).isEqualTo(2);
            assertThat(attempt2Ref.get().getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCEEDED);
            assertThat(receiver.recordedRequests()).hasSize(1);
        }
    }

    private HookflowKafkaProperties defaultKafkaProps() {
        return new HookflowKafkaProperties(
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
        );
    }

    private Delivery sampleDelivery(String url, Instant createdAt) {
        Tenant tenant = new Tenant("Acme", createdAt);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, url, "Mock", 3000, "enc", createdAt);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("paymentId", "PAY-REC-1"),
                EventStatus.ACCEPTED,
                createdAt
        );
        return new Delivery(UUID.randomUUID(), event, endpoint, createdAt);
    }

    private ClaimedOutboxEvent toClaimedOutbox(OutboxEvent outbox) {
        return new ClaimedOutboxEvent(
                outbox.getId(),
                outbox.getDeliveryId(),
                outbox.getEventType(),
                outbox.getPayload(),
                outbox.getLeaseToken(),
                outbox.getPublishAttempts()
        );
    }

    private ClaimedDelivery toClaimedDelivery(Delivery delivery, UUID leaseToken) {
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

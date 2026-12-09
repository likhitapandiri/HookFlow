package com.hookflow.delivery.dispatch;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Module 3.1 failure simulations demonstrating why direct database-to-broker
 * publishing (dual writes) is unsafe without a Transactional Outbox.
 */
class DualWriteFailureSimulationTest {

    private final Instant now = Instant.parse("2026-12-08T13:00:00Z");

    @Test
    void dbCommitThenBrokerFailureCausesLostDelivery() {
        List<UUID> committedDeliveries = new ArrayList<>();
        List<DeliveryDispatchPayload> brokerMessages = new ArrayList<>();

        UUID deliveryId = UUID.randomUUID();
        DeliveryDispatchPayload payload = samplePayload(deliveryId);

        // Step 1: PostgreSQL commits delivery
        committedDeliveries.add(deliveryId);

        // Step 2: Application crashes or broker is unavailable before Kafka send completes
        DeliveryDispatchPort failingBroker = payloads -> {
            throw new IllegalStateException("Kafka broker unreachable");
        };

        assertThatThrownBy(() -> failingBroker.dispatch(List.of(payload)))
                .isInstanceOf(IllegalStateException.class);

        // Result: Delivery exists in PostgreSQL, but broker never received it (Lost Delivery)
        assertThat(committedDeliveries).containsExactly(deliveryId);
        assertThat(brokerMessages).isEmpty();
    }

    @Test
    void brokerPublishThenDbFailureCausesPhantomMessage() {
        List<UUID> committedDeliveries = new ArrayList<>();
        List<DeliveryDispatchPayload> brokerMessages = new ArrayList<>();

        UUID deliveryId = UUID.randomUUID();
        DeliveryDispatchPayload payload = samplePayload(deliveryId);

        // Step 1: Broker accepts message
        DeliveryDispatchPort directBroker = brokerMessages::addAll;
        directBroker.dispatch(List.of(payload));

        // Step 2: PostgreSQL write/commit fails
        Runnable failingDbCommit = () -> {
            throw new IllegalStateException("PostgreSQL connection lost during commit");
        };

        assertThatThrownBy(failingDbCommit::run)
                .isInstanceOf(IllegalStateException.class);

        // Result: Broker has deliveryId, but PostgreSQL has no matching row (Phantom Message)
        assertThat(brokerMessages).extracting(DeliveryDispatchPayload::deliveryId).containsExactly(deliveryId);
        assertThat(committedDeliveries).isEmpty();
    }

    @Test
    void syncBrokerPublishInsideDbTransactionCouplesApiAvailabilityToBroker() {
        List<UUID> dbPendingBuffer = new ArrayList<>();
        List<UUID> dbCommitted = new ArrayList<>();

        UUID deliveryId = UUID.randomUUID();
        DeliveryDispatchPayload payload = samplePayload(deliveryId);

        DeliveryDispatchPort failingBroker = payloads -> {
            throw new IllegalStateException("Kafka timeout");
        };

        try {
            dbPendingBuffer.add(deliveryId);
            failingBroker.dispatch(List.of(payload));
            dbCommitted.addAll(dbPendingBuffer);
        } catch (RuntimeException ex) {
            // Transaction rolls back valid DB work because broker failed
            dbPendingBuffer.clear();
        }

        // Result: Healthy PostgreSQL lost a valid event solely because the broker timed out
        assertThat(dbCommitted).isEmpty();
    }

    @Test
    void partialBatchPublishLeavesMixedStateBetweenDbAndBroker() {
        List<UUID> committedDeliveries = new ArrayList<>();
        List<DeliveryDispatchPayload> brokerMessages = new ArrayList<>();

        DeliveryDispatchPayload d1 = samplePayload(UUID.randomUUID());
        DeliveryDispatchPayload d2 = samplePayload(UUID.randomUUID());
        committedDeliveries.add(d1.deliveryId());
        committedDeliveries.add(d2.deliveryId());

        DeliveryDispatchPort crashingMidBatchBroker = payloads -> {
            brokerMessages.add(payloads.get(0));
            throw new IllegalStateException("Crash after publishing first delivery");
        };

        assertThatThrownBy(() -> crashingMidBatchBroker.dispatch(List.of(d1, d2)))
                .isInstanceOf(IllegalStateException.class);

        // Result: DB has 2 deliveries, broker only received 1 (Partial Fan-out)
        assertThat(committedDeliveries).hasSize(2);
        assertThat(brokerMessages).containsExactly(d1);
    }

    private DeliveryDispatchPayload samplePayload(UUID deliveryId) {
        return new DeliveryDispatchPayload(
                deliveryId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                now
        );
    }
}

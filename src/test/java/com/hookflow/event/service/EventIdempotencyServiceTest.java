package com.hookflow.event.service;

import com.hookflow.common.exception.IdempotencyConflictException;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventIdempotencyServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EventIdempotencyService service = new EventIdempotencyService(objectMapper);

    @Test
    void normalizesAndValidatesIdempotencyKeys() {
        assertThat(service.normalizeKey(null)).isNull();
        assertThat(service.normalizeKey("  pay-101_a:b.c  ")).isEqualTo("pay-101_a:b.c");

        assertThatThrownBy(() -> service.normalizeKey("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be blank");

        assertThatThrownBy(() -> service.normalizeKey("k".repeat(129)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("128");

        assertThatThrownBy(() -> service.normalizeKey("bad key with spaces"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void computesCanonicalHashIndependentOfJsonPropertyOrder() {
        var payloadA = objectMapper.readTree("{\"amount\":1500,\"meta\":{\"currency\":\"INR\",\"id\":\"1\"}}");
        var payloadB = objectMapper.readTree("{\"meta\":{\"id\":\"1\",\"currency\":\"INR\"},\"amount\":1500}");
        var payloadDifferent = objectMapper.readTree("{\"amount\":2500,\"meta\":{\"currency\":\"INR\",\"id\":\"1\"}}");

        String hashA = service.computeRequestHash("payment.success", payloadA);
        String hashB = service.computeRequestHash("payment.success", payloadB);
        String hashDifferent = service.computeRequestHash("payment.success", payloadDifferent);

        assertThat(hashA).hasSize(64).isEqualTo(hashB);
        assertThat(hashA).isNotEqualTo(hashDifferent);
    }

    @Test
    void detectsConflictWhenSameKeyHasDifferentRequestHash() {
        var payload = objectMapper.createObjectNode().put("amount", 1500);
        String originalHash = service.computeRequestHash("payment.success", payload);
        Event existing = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                payload,
                EventStatus.ACCEPTED,
                "pay-101",
                originalHash,
                Instant.now()
        );

        assertThatCode(() -> service.validateMatchingRequest(existing, originalHash))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> service.validateMatchingRequest(existing, "different-hash"))
                .isInstanceOf(IdempotencyConflictException.class);
    }
}

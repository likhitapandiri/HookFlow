package com.hookflow.messaging.consumer;

import com.hookflow.common.time.TimeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProcessedMessageServiceTest {

    @Mock
    private ProcessedKafkaMessageRepository repository;
    @Mock
    private TimeService timeService;
    @Mock
    private EntityManager entityManager;

    private ProcessedMessageService service;

    @BeforeEach
    void setUp() {
        service = new ProcessedMessageService(repository, timeService);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    @Test
    void checksAlreadyProcessedByMessageId() {
        UUID messageId = UUID.randomUUID();
        when(repository.existsById(messageId)).thenReturn(true);

        assertThat(service.isAlreadyProcessed(null)).isFalse();
        assertThat(service.isAlreadyProcessed(messageId)).isTrue();
    }

    @Test
    void markProcessedExecutesIdempotentInsertOnConflictDoNothing() {
        UUID messageId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-12T12:00:00Z");

        Query query = mock(Query.class);
        when(timeService.now()).thenReturn(now);
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(query);

        service.markProcessed(messageId, deliveryId, "hookflow-delivery-workers", "hookflow.delivery.ready", 1, 42L);

        verify(query).setParameter("messageId", messageId);
        verify(query).setParameter("deliveryId", deliveryId);
        verify(query).setParameter("consumerGroup", "hookflow-delivery-workers");
        verify(query).setParameter("topic", "hookflow.delivery.ready");
        verify(query).setParameter("partitionId", 1);
        verify(query).setParameter("offsetValue", 42L);
        verify(query).setParameter("processedAt", now);
        verify(query).executeUpdate();
    }

    @Test
    void ignoresMarkProcessedWhenMessageIdIsNull() {
        service.markProcessed(null, UUID.randomUUID(), "group", "topic", 0, 1L);
        verifyNoInteractions(entityManager);
    }
}

package com.hookflow.delivery.worker;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.service.DeliveryClaimService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryRetrySchedulerTest {

    @Mock
    private DeliveryClaimService deliveryClaimService;
    @Mock
    private DeliveryWorker deliveryWorker;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ClaimedDelivery claimed(UUID deliveryId) {
        return new ClaimedDelivery(
                deliveryId,
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                Instant.parse("2026-12-13T12:00:00Z"),
                UUID.randomUUID(),
                "https://example.com/hook",
                5000,
                UUID.randomUUID()
        );
    }

    @Test
    void claimsAndProcessesDueRetriesInOrder() {
        ClaimedDelivery first = claimed(UUID.randomUUID());
        ClaimedDelivery second = claimed(UUID.randomUUID());
        DeliveryRetryScheduler scheduler = new DeliveryRetryScheduler(deliveryClaimService, deliveryWorker, 10);

        when(deliveryClaimService.claimDueRetries(10)).thenReturn(List.of(first, second));
        when(deliveryWorker.processDelivery(first)).thenReturn(true);
        when(deliveryWorker.processDelivery(second)).thenReturn(true);

        int count = scheduler.processDueRetries();

        assertThat(count).isEqualTo(2);
        verify(deliveryClaimService).claimDueRetries(10);
        verify(deliveryWorker).processDelivery(first);
        verify(deliveryWorker).processDelivery(second);
    }

    @Test
    void stopsBatchEarlyWhenWorkerIsInterrupted() {
        ClaimedDelivery first = claimed(UUID.randomUUID());
        ClaimedDelivery second = claimed(UUID.randomUUID());
        DeliveryRetryScheduler scheduler = new DeliveryRetryScheduler(deliveryClaimService, deliveryWorker, 10);

        when(deliveryClaimService.claimDueRetries(10)).thenReturn(List.of(first, second));
        when(deliveryWorker.processDelivery(first)).thenReturn(false);

        int count = scheduler.processDueRetries();

        assertThat(count).isEqualTo(1);
        verify(deliveryWorker).processDelivery(first);
        verifyNoMoreInteractions(deliveryWorker);
    }
}

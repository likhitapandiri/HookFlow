package com.hookflow.delivery.worker;

import com.hookflow.delivery.dto.AttemptContext;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.http.WebhookHttpClient;
import com.hookflow.delivery.http.WebhookHttpResult;
import com.hookflow.delivery.service.DeliveryAttemptService;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.service.DeliveryExecutionService;
import com.hookflow.delivery.service.StaleDeliveryLeaseException;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.tenant.entity.Tenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryWorkerTest {

    @Mock
    private DeliveryClaimService deliveryClaimService;
    @Mock
    private DeliveryAttemptService deliveryAttemptService;
    @Mock
    private DeliveryExecutionService deliveryExecutionService;
    @Mock
    private WebhookHttpClient webhookHttpClient;

    private DeliveryWorker worker;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Instant now = Instant.parse("2026-12-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        worker = new DeliveryWorker(
                deliveryClaimService,
                deliveryAttemptService,
                deliveryExecutionService,
                webhookHttpClient,
                10
        );
    }

    private Delivery sampleDelivery(UUID deliveryId) {
        Tenant tenant = new Tenant("Acme", now);
        WebhookEndpoint endpoint = new WebhookEndpoint(tenant, "https://example.com/hook", null, 5000, "enc", now);
        Event event = new Event(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-1"),
                EventStatus.ACCEPTED,
                now
        );
        return new Delivery(deliveryId, event, endpoint, now);
    }

    private ClaimedDelivery claimedFor(Delivery delivery, UUID leaseToken) {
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

    @Test
    void recordsSucceededAttemptWithResponseBodyOnHttp200() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = sampleDelivery(deliveryId);
        ClaimedDelivery claimed = claimedFor(delivery, leaseToken);

        when(deliveryClaimService.claimPendingDeliveries(10)).thenReturn(List.of(claimed));
        when(deliveryExecutionService.loadClaimedDelivery(deliveryId, leaseToken)).thenReturn(delivery);
        when(deliveryAttemptService.startAttempt(deliveryId, leaseToken)).thenReturn(new AttemptContext(attemptId, 1));
        when(webhookHttpClient.send(delivery.getEvent(), delivery.getEndpoint(), deliveryId, 1))
                .thenReturn(new WebhookHttpResult(200, "{\"ok\":true}"));

        worker.processPendingDeliveries();

        verify(deliveryAttemptService).markSucceeded(deliveryId, attemptId, leaseToken, 200, "{\"ok\":true}");
    }

    @Test
    void recordsFailedAttemptOnIoException() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = sampleDelivery(deliveryId);
        ClaimedDelivery claimed = claimedFor(delivery, leaseToken);

        when(deliveryClaimService.claimPendingDeliveries(10)).thenReturn(List.of(claimed));
        when(deliveryExecutionService.loadClaimedDelivery(deliveryId, leaseToken)).thenReturn(delivery);
        when(deliveryAttemptService.startAttempt(deliveryId, leaseToken)).thenReturn(new AttemptContext(attemptId, 1));
        when(webhookHttpClient.send(delivery.getEvent(), delivery.getEndpoint(), deliveryId, 1))
                .thenThrow(new IOException("connection reset"));

        worker.processPendingDeliveries();

        verify(deliveryAttemptService).markFailed(
                deliveryId,
                attemptId,
                leaseToken,
                null,
                null,
                "Network failure: IOException",
                true
        );
    }

    @Test
    void recordsPermanentFailureOnInvalidDestinationException() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = sampleDelivery(deliveryId);
        ClaimedDelivery claimed = claimedFor(delivery, leaseToken);

        when(deliveryClaimService.claimPendingDeliveries(10)).thenReturn(List.of(claimed));
        when(deliveryExecutionService.loadClaimedDelivery(deliveryId, leaseToken)).thenReturn(delivery);
        when(deliveryAttemptService.startAttempt(deliveryId, leaseToken)).thenReturn(new AttemptContext(attemptId, 1));
        when(webhookHttpClient.send(delivery.getEvent(), delivery.getEndpoint(), deliveryId, 1))
                .thenThrow(new IllegalArgumentException("Invalid URI"));

        worker.processPendingDeliveries();

        verify(deliveryAttemptService).markFailed(
                deliveryId,
                attemptId,
                leaseToken,
                null,
                null,
                "Invalid destination URI: IllegalArgumentException",
                false
        );
    }

    @Test
    void forwardsRetryAfterHeaderOnHttp429() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = sampleDelivery(deliveryId);
        ClaimedDelivery claimed = claimedFor(delivery, leaseToken);

        when(deliveryClaimService.claimPendingDeliveries(10)).thenReturn(List.of(claimed));
        when(deliveryExecutionService.loadClaimedDelivery(deliveryId, leaseToken)).thenReturn(delivery);
        when(deliveryAttemptService.startAttempt(deliveryId, leaseToken)).thenReturn(new AttemptContext(attemptId, 1));
        when(webhookHttpClient.send(delivery.getEvent(), delivery.getEndpoint(), deliveryId, 1))
                .thenReturn(new WebhookHttpResult(429, "rate limited", "45"));

        worker.processPendingDeliveries();

        verify(deliveryAttemptService).markFailed(
                deliveryId,
                attemptId,
                leaseToken,
                429,
                "rate limited",
                "Transient HTTP 429",
                true,
                "45"
        );
    }

    @Test
    void skipsExecutionGracefullyWhenLeaseIsStale() {
        UUID deliveryId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();
        Delivery delivery = sampleDelivery(deliveryId);
        ClaimedDelivery claimed = claimedFor(delivery, leaseToken);

        when(deliveryExecutionService.loadClaimedDelivery(deliveryId, leaseToken))
                .thenThrow(new StaleDeliveryLeaseException("lease expired"));

        boolean result = worker.processDelivery(claimed);

        assertThat(result).isTrue();
        verifyNoInteractions(webhookHttpClient, deliveryAttemptService);
    }
}

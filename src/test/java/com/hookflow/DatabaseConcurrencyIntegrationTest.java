package com.hookflow;

import com.hookflow.common.time.TimeService;
import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.repository.DeliveryRepository;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.endpoint.dto.CreateEndpointRequest;
import com.hookflow.endpoint.entity.WebhookEndpoint;
import com.hookflow.endpoint.repository.EndpointSubscriptionRepository;
import com.hookflow.endpoint.repository.WebhookEndpointRepository;
import com.hookflow.endpoint.service.WebhookEndpointService;
import com.hookflow.event.entity.Event;
import com.hookflow.event.entity.EventStatus;
import com.hookflow.event.repository.EventRepository;
import com.hookflow.security.SecretEncryptionService;
import com.hookflow.tenant.entity.Tenant;
import com.hookflow.tenant.repository.TenantRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class DatabaseConcurrencyIntegrationTest {

    @Autowired
    private TenantRepository tenantRepository;
    @Autowired
    private WebhookEndpointRepository endpointRepository;
    @Autowired
    private EndpointSubscriptionRepository subscriptionRepository;
    @Autowired
    private WebhookEndpointService endpointService;
    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private DeliveryRepository deliveryRepository;
    @Autowired
    private DeliveryClaimService deliveryClaimService;
    @Autowired
    private SecretEncryptionService encryptionService;
    @Autowired
    private TimeService timeService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void onlyOneWorkerWinsConcurrentClaimOnSameDelivery() throws Exception {
        var now = timeService.now();
        Tenant tenant = tenantRepository.save(new Tenant("Concurrency-" + UUID.randomUUID(), now));
        WebhookEndpoint endpoint = endpointRepository.save(new WebhookEndpoint(
                tenant, "https://example.com/hook", null, 5000, encryptionService.encrypt("sec"), now
        ));
        Event event = eventRepository.save(new Event(
                UUID.randomUUID(),
                tenant.getId(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-CONC"),
                EventStatus.ACCEPTED,
                now
        ));
        Delivery delivery = deliveryRepository.save(new Delivery(UUID.randomUUID(), event, endpoint, now));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<Optional<ClaimedDelivery>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return deliveryClaimService.claimPendingDeliveryById(delivery.getId());
                }));
            }

            ready.await();
            start.countDown();

            int winners = 0;
            for (Future<Optional<ClaimedDelivery>> future : futures) {
                if (future.get().isPresent()) {
                    winners++;
                }
            }

            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void optimisticLockRejectsStaleEndpointUpdate() {
        var now = timeService.now();
        Tenant tenant = tenantRepository.save(new Tenant("OptLock-" + UUID.randomUUID(), now));
        var created = endpointService.create(tenant.getId(), new CreateEndpointRequest(
                "https://example.com/v1", "initial", 5000, List.of("payment.success")
        ));
        UUID endpointId = created.endpoint().id();

        WebhookEndpoint copyA = endpointRepository.findById(endpointId).orElseThrow();
        WebhookEndpoint copyB = endpointRepository.findById(endpointId).orElseThrow();

        copyA.updateConfiguration("https://example.com/v2", "update-A", 6000, now.plusSeconds(1));
        endpointRepository.saveAndFlush(copyA);

        copyB.updateConfiguration("https://example.com/v3", "update-B", 7000, now.plusSeconds(2));
        assertThatThrownBy(() -> endpointRepository.saveAndFlush(copyB))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void concurrentDuplicateSubscriptionsAreSafeWithoutErrors() throws Exception {
        var now = timeService.now();
        Tenant tenant = tenantRepository.save(new Tenant("SubRace-" + UUID.randomUUID(), now));
        var created = endpointService.create(tenant.getId(), new CreateEndpointRequest(
                "https://example.com/sub", "sub", 5000, List.of("order.created")
        ));
        UUID endpointId = created.endpoint().id();

        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    endpointService.addSubscription(tenant.getId(), endpointId, "payment.success");
                    return null;
                }));
            }

            ready.await();
            start.countDown();

            for (Future<?> future : futures) {
                future.get();
            }

            assertThat(subscriptionRepository.findByEndpoint_Id(endpointId))
                    .extracting("eventType")
                    .containsExactlyInAnyOrder("order.created", "payment.success");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void atomicConditionalClaimUpdatesOnlyMatchingVersionAndPendingStatus() {
        var now = timeService.now();
        Tenant tenant = tenantRepository.save(new Tenant("Cas-" + UUID.randomUUID(), now));
        WebhookEndpoint endpoint = endpointRepository.save(new WebhookEndpoint(
                tenant, "https://example.com/cas", null, 5000, encryptionService.encrypt("sec"), now
        ));
        Event event = eventRepository.save(new Event(
                UUID.randomUUID(),
                tenant.getId(),
                "payment.success",
                objectMapper.createObjectNode().put("id", "PAY-CAS"),
                EventStatus.ACCEPTED,
                now
        ));
        Delivery delivery = deliveryRepository.save(new Delivery(UUID.randomUUID(), event, endpoint, now));

        Integer first = transactionTemplate.execute(status -> deliveryRepository.atomicClaimPendingDelivery(
                delivery.getId(),
                delivery.getVersion(),
                UUID.randomUUID(),
                "worker-a",
                now,
                now.plusSeconds(45)
        ));

        Integer second = transactionTemplate.execute(status -> deliveryRepository.atomicClaimPendingDelivery(
                delivery.getId(),
                delivery.getVersion(),
                UUID.randomUUID(),
                "worker-b",
                now,
                now.plusSeconds(45)
        ));

        assertThat(first).isEqualTo(1);
        assertThat(second).isZero();
    }
}

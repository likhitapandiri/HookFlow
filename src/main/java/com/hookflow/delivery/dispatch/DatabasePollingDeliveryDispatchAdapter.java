package com.hookflow.delivery.dispatch;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Module 3.1 safe dispatch adapter.
 *
 * <p>Deliberately avoids direct database-to-Kafka dual writes: created deliveries remain
 * durably stored in PostgreSQL with {@code status = PENDING} and are picked up by
 * {@code DeliveryWorker} until Module 3.2 introduces the {@code outbox_events} table.
 */
@Slf4j
@Component
public class DatabasePollingDeliveryDispatchAdapter implements DeliveryDispatchPort {

    @Override
    public void dispatch(List<DeliveryDispatchPayload> payloads) {
        if (payloads == null || payloads.isEmpty()) {
            return;
        }
        log.debug(
                "Queued {} deliveries in PostgreSQL for worker polling (no direct broker dual-write)",
                payloads.size()
        );
    }
}

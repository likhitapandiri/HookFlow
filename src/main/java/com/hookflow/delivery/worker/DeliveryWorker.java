
package com.hookflow.delivery.worker;

import com.hookflow.delivery.dto.ClaimedDelivery;
import com.hookflow.delivery.entity.Delivery;
import com.hookflow.delivery.http.WebhookHttpClient;
import com.hookflow.delivery.http.WebhookHttpResult;
import com.hookflow.delivery.service.DeliveryClaimService;
import com.hookflow.delivery.service.DeliveryExecutionService;
import com.hookflow.delivery.service.DeliveryResultService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class DeliveryWorker {

    private final DeliveryClaimService deliveryClaimService;
    private final DeliveryExecutionService deliveryExecutionService;
    private final DeliveryResultService deliveryResultService;
    private final WebhookHttpClient webhookHttpClient;

    @Value("${hookflow.delivery.worker.batch-size:10}")
    private int batchSize;

    @Scheduled(
            fixedDelayString =
                    "${hookflow.delivery.worker.fixed-delay:1000}"
    )
    public void processPendingDeliveries() {

        List<ClaimedDelivery> claimedDeliveries =
                deliveryClaimService.claimPendingDeliveries(batchSize);

        for (ClaimedDelivery claimedDelivery : claimedDeliveries) {
            processDelivery(claimedDelivery.deliveryId());
        }
    }

    private void processDelivery(UUID deliveryId) {

        try {
            Delivery delivery =
                    deliveryExecutionService.loadClaimedDelivery(
                            deliveryId
                    );

            WebhookHttpResult result = webhookHttpClient.send(
                    delivery.getEvent(),
                    delivery.getEndpoint()
            );

            if (result.isSuccessful()) {

                deliveryResultService.markDelivered(
                        deliveryId,
                        result.statusCode()
                );

                log.info(
                        "Webhook delivery succeeded. deliveryId={}, status={}",
                        deliveryId,
                        result.statusCode()
                );

            } else {

                deliveryResultService.markFailed(
                        deliveryId,
                        result.statusCode(),
                        "Endpoint returned HTTP " + result.statusCode()
                );

                log.warn(
                        "Webhook delivery failed. deliveryId={}, status={}",
                        deliveryId,
                        result.statusCode()
                );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            log.warn(
                    "Delivery worker interrupted. deliveryId={}",
                    deliveryId
            );

        } catch (Exception exception) {

            deliveryResultService.markFailed(
                    deliveryId,
                    null,
                    "HTTP delivery failed: "
                            + exception.getClass().getSimpleName()
            );

            log.error(
                    "Webhook delivery failed. deliveryId={}",
                    deliveryId,
                    exception
            );
        }
    }
}

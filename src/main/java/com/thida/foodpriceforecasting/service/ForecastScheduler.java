package com.thida.foodpriceforecasting.service;

/**
 * The event listener itself only submits work. The actual scan runs through
 * the separate bean’s @Async method, avoiding Spring’s self-invocation
 * limitation.
 */

import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.event.MonitoringUpdatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnProperty(
        prefix = "forecast",
        name = "scheduler-enabled",
        havingValue = "true"
)
public class ForecastScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(ForecastScheduler.class);

    private final ForecastProperties properties;
    private final ForecastWorker worker;

    private volatile boolean applicationReady;

    public ForecastScheduler(
            ForecastProperties properties,
            ForecastWorker worker
    ) {
        this.properties = properties;
        this.worker = worker;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    public void onApplicationReady() {
        applicationReady = true;
        requestScan();
        requestRetryCheck();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMonitoringUpdated(MonitoringUpdatedEvent event) {
        requestScan();
    }

    @Scheduled(
            fixedDelayString = "${forecast.scan-interval}",
            initialDelayString = "${forecast.scan-interval}"
    )
    public void scheduledScan() {
        requestScan();
    }

    @Scheduled(
            fixedDelayString = "${forecast.retry-check-interval}",
            initialDelayString = "${forecast.retry-check-interval}"
    )
    public void scheduledRetryCheck() {
        requestRetryCheck();
    }

    public void requestScan() {
        if (!enabled() || !worker.reserveScan()) {
            return;
        }

        try {
            worker.scan();
        } catch (RuntimeException exception) {
            worker.releaseScan();

            // Submission errors must not propagate into monitoring.
            log.error(
                    "Unable to submit forecast scan; "
                            + "the backup scan remains available",
                    exception);
        }
    }

    public void requestRetryCheck() {
        if (!enabled() || !worker.reserveRetryCheck()) {
            return;
        }

        try {
            worker.retryDue();
        } catch (RuntimeException exception) {
            worker.releaseRetryCheck();
            log.error(
                    "Unable to submit forecast retry check",
                    exception);
        }
    }

    private boolean enabled() {
        return applicationReady
                && Boolean.TRUE.equals(properties.getSchedulerEnabled());
    }
}


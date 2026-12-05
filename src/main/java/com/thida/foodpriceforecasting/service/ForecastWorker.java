package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.config.ForecastSchedulerConfiguration;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.ForecastRunRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@ConditionalOnProperty(
        prefix = "forecast",
        name = "scheduler-enabled",
        havingValue = "true"
)
public class ForecastWorker {

    private static final Logger log =
            LoggerFactory.getLogger(ForecastWorker.class);

    private final ForecastProperties properties;
    private final RegionalFoodPriceRepository prices;
    private final ForecastRunRepository runs;
    private final ForecastService forecasts;
    private final Clock clock;

    private final AtomicBoolean scanQueued = new AtomicBoolean();
    private final AtomicBoolean retryQueued = new AtomicBoolean();

    // Accessed only by the single forecasting worker thread.
    private boolean recoveryConfirmed;

    public ForecastWorker(
            ForecastProperties properties,
            RegionalFoodPriceRepository prices,
            ForecastRunRepository runs,
            ForecastService forecasts,
            @Qualifier("forecastPreparationClock") Clock clock
    ) {
        properties.validateScheduling();
        this.properties = properties;
        this.prices = prices;
        this.runs = runs;
        this.forecasts = forecasts;
        this.clock = clock;
    }

    public boolean reserveScan() {
        return scanQueued.compareAndSet(false, true);
    }

    public boolean reserveRetryCheck() {
        return retryQueued.compareAndSet(false, true);
    }

    public void releaseScan() {
        scanQueued.set(false);
    }

    public void releaseRetryCheck() {
        retryQueued.set(false);
    }

    @Async(ForecastSchedulerConfiguration.EXECUTOR_NAME)
    public void scan() {
        // Permit one follow-up scan to be queued while this scan is active.
        releaseScan();

        if (!readyForWork()) {
            return;
        }

        try {
            for (var candidate : prices.findForecastCandidates()) {
                scanCombination(candidate);
            }
        } catch (RuntimeException exception) {
            log.error(
                    "Forecast scan failed; a later scan will try again",
                    exception);
        }
    }

    private void scanCombination(
            RegionalFoodPriceRepository.ForecastCandidate candidate
    ) {
        var selection = new ForecastPreparationSelection(
                candidate.getRegionId(),
                candidate.getFoodId(),
                candidate.getUnit());

        try {
            var latestMonth = candidate.getLatestMonth();

            if (latestMonth == null) {
                return;
            }

            runs.clearSupersededRetries(
                    selection.regionId(),
                    selection.foodId(),
                    selection.unit(),
                    latestMonth);

            ForecastRun previous = runs
                    .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                            selection.regionId(),
                            selection.foodId(),
                            selection.unit())
                    .orElse(null);

            if (previous != null
                    && !latestMonth.isAfter(previous.getForecastOrigin())) {
                return;
            }

            // execute() already calls ForecastPreparationService.
            // Preparation enforces the existing history and eligibility rules.
            ForecastRun completed = forecasts.execute(selection);

            if (completed.getStatus() == ForecastRunStatus.FAILED) {
                log.warn(
                        "Automatic forecast failed for {}: {}",
                        selection,
                        completed.getErrorMessage());
            }

        } catch (ValidationException | ResourceNotFoundException exception) {
            // No attempt is created when preparation rejects the combination.
            // The next scan will reconsider it.
            log.info(
                    "Forecast combination {} is not currently eligible: {}",
                    selection,
                    exception.getMessage());

        } catch (RuntimeException exception) {
            log.error(
                    "Automatic forecasting failed for {}; continuing "
                            + "with other combinations",
                    selection,
                    exception);
        }
    }

    @Async(ForecastSchedulerConfiguration.EXECUTOR_NAME)
    public void retryDue() {
        releaseRetryCheck();

        if (!readyForWork()) {
            return;
        }

        try {
            var due = runs.findDueRetries(
                    ForecastRunStatus.FAILED,
                    clock.instant(),
                    Constants.MAX_ATTEMPTS);

            for (ForecastRun run : due) {
                retryAttempt(run);
            }

        } catch (RuntimeException exception) {
            log.error(
                    "Forecast retry check failed; a later check will try again",
                    exception);
        }
    }

    private void retryAttempt(ForecastRun run) {
        try {
            Long regionId = run.getRegion().getRegionId();
            Long foodId = run.getFood().getFoodId();

            var bounds = prices.findForecastHistoryBounds(
                    regionId, foodId, run.getUnit());

            if (bounds == null || bounds.getLatestMonth() == null) {
                runs.clearPendingRetry(run.getForecastRunId());
                log.warn(
                        "Automatic retry cancelled for run {}: "
                                + "WFP history is unavailable",
                        run.getForecastRunId());
                return;
            }

            var latestMonth = bounds.getLatestMonth();

            if (latestMonth.isAfter(run.getForecastOrigin())) {
                runs.clearSupersededRetries(
                        regionId, foodId, run.getUnit(), latestMonth);
                return;
            }

            if (latestMonth.isBefore(run.getForecastOrigin())) {
                runs.clearPendingRetry(run.getForecastRunId());
                log.warn(
                        "Automatic retry cancelled for run {}: "
                                + "the latest WFP month moved backwards",
                        run.getForecastRunId());
                return;
            }

            // Enforces due time, latest attempt, retryability and budget again.
            forecasts.retry(run.getForecastRunId());

        } catch (ValidationException
                 | ResourceNotFoundException
                 | IllegalArgumentException exception) {
            runs.clearPendingRetry(run.getForecastRunId());
            log.warn(
                    "Automatic retry cancelled for run {}: {}",
                    run.getForecastRunId(),
                    exception.getMessage());

        } catch (RuntimeException exception) {
            // A concurrent explicit manual operation may temporarily hold
            // ForecastService's execution guard. Do not reset its retry group.
            log.error(
                    "Automatic retry could not execute for run {}",
                    run.getForecastRunId(),
                    exception);
        }
    }

    private boolean readyForWork() {
        if (!Boolean.TRUE.equals(properties.getSchedulerEnabled())) {
            return false;
        }

        if (!recoveryConfirmed) {
            try {
                /*
                ForecastService's existing ApplicationReadyEvent recovery runs
                first. Confirm it through the same idempotent recovery method
                before the first automatic operation.
                 */
                forecasts.recoverStaleRunningRuns();
                recoveryConfirmed = true;
            } catch (RuntimeException exception) {
                log.error(
                        "Forecast startup recovery could not be confirmed; "
                                + "automatic forecasting is postponed",
                        exception);
                return false;
            }
        }

        return true;
    }
}

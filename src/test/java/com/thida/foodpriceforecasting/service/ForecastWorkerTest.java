package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.config.ForecastSchedulerConfiguration;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.ForecastRunRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ForecastWorkerTest {

    private static final Instant NOW =
            Instant.parse("2026-12-04T12:00:00Z");

    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 11, 1);

    private ForecastProperties properties;
    private RegionalFoodPriceRepository prices;
    private ForecastRunRepository runs;
    private ForecastService forecasts;
    private ForecastWorker worker;

    private final ForecastPreparationSelection selection =
            new ForecastPreparationSelection(6L, 145L, "KG");

    @BeforeEach
    void setUp() {
        properties = new ForecastProperties();
        properties.setSchedulerEnabled(true);
        properties.setScanInterval(Duration.ofHours(24));
        properties.setRetryCheckInterval(Duration.ofMinutes(1));

        prices = mock(RegionalFoodPriceRepository.class);
        runs = mock(ForecastRunRepository.class);
        forecasts = mock(ForecastService.class);

        worker = new ForecastWorker(
                properties,
                prices,
                runs,
                forecasts,
                Clock.fixed(NOW, ZoneOffset.UTC));

        // Build and stub the helper mock before starting outer stubbing.
        var firstCandidate = candidate(145L, ORIGIN);

        when(prices.findForecastCandidates())
                .thenReturn(List.of(firstCandidate));

        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenReturn(Optional.empty());

        doReturn(completed(ORIGIN))
                .when(forecasts).execute(any());

        when(runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS))
                .thenReturn(List.of());
    }

    @Test
    void initialScanConfirmsRecoveryBeforeForecasting() {
        worker.scan();

        var order = inOrder(forecasts);
        order.verify(forecasts).recoverStaleRunningRuns();
        order.verify(forecasts).execute(selection);
    }

    @Test
    void sameMonthAndRevisionsDoNotGenerateAnotherForecast() {
        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenReturn(Optional.of(completed(ORIGIN)));

        // Price and external-factor revisions leave the WFP month unchanged.
        worker.scan();
        worker.scan();

        verify(forecasts, never()).execute(any());
    }

    @Test
    void advancedWfpMonthGeneratesANewForecast() {
        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenReturn(Optional.of(
                        completed(ORIGIN.minusMonths(1))));

        worker.scan();

        verify(forecasts).execute(selection);
        verify(runs).clearSupersededRetries(
                6L, 145L, "KG", ORIGIN);
    }

    @Test
    void failedSameOriginDoesNotStartANewRetryGroup() {
        var failed = completed(ORIGIN);
        failed.setStatus(ForecastRunStatus.FAILED);

        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenReturn(Optional.of(failed));

        worker.scan();

        verify(forecasts, never()).execute(any());
    }

    @Test
    void previouslyIneligibleCombinationIsReconsidered() {
        AtomicReference<ForecastRun> latest =
                new AtomicReference<>();

        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenAnswer(invocation ->
                        Optional.ofNullable(latest.get()));

        doThrow(new ValidationException(
                "Not enough observed months"))
                .doAnswer(invocation -> {
                    var run = completed(ORIGIN);
                    latest.set(run);
                    return run;
                })
                .when(forecasts).execute(selection);

        worker.scan();
        worker.scan();
        worker.scan();

        verify(forecasts, times(2)).execute(selection);
    }

    @Test
    void oneCombinationFailureDoesNotStopAnother() {
        var firstCandidate = candidate(145L, ORIGIN);
        var secondCandidate = candidate(146L, ORIGIN);

        when(prices.findForecastCandidates()).thenReturn(
                List.of(firstCandidate, secondCandidate));

        doThrow(new IllegalStateException("Controlled failure"))
                .when(forecasts).execute(selection);

        worker.scan();

        verify(forecasts).execute(
                new ForecastPreparationSelection(6L, 146L, "KG"));
    }

    @Test
    void dueRetryUsesExistingRetryMethod() {
        var run = retryRun();

        var bounds = mock(
                RegionalFoodPriceRepository.ForecastHistoryBounds.class);

        when(bounds.getLatestMonth()).thenReturn(ORIGIN);
        when(prices.findForecastHistoryBounds(6L, 145L, "KG"))
                .thenReturn(bounds);

        when(runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS))
                .thenReturn(List.of(run));

        worker.retryDue();

        verify(forecasts).retry(10L);
        verify(forecasts, never()).execute(any());
    }

    @Test
    void newerWfpMonthCancelsOldRetry() {
        var run = retryRun();

        var bounds = mock(
                RegionalFoodPriceRepository.ForecastHistoryBounds.class);

        when(bounds.getLatestMonth())
                .thenReturn(ORIGIN.plusMonths(1));

        when(prices.findForecastHistoryBounds(6L, 145L, "KG"))
                .thenReturn(bounds);

        when(runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS))
                .thenReturn(List.of(run));

        worker.retryDue();

        verify(forecasts, never()).retry(anyLong());
        verify(runs).clearSupersededRetries(
                6L, 145L, "KG", ORIGIN.plusMonths(1));
    }

    @Test
    void failedRecoveryPreventsAutomaticExecution() {
        doThrow(new IllegalStateException("Database unavailable"))
                .when(forecasts).recoverStaleRunningRuns();

        worker.scan();
        worker.retryDue();

        verify(forecasts, never()).execute(any());
        verify(forecasts, never()).retry(anyLong());
    }

    @Test
    void queueReservationsAreCoalescedAndReleasedWhenWorkStarts() {
        assertTrue(worker.reserveScan());
        assertFalse(worker.reserveScan());

        worker.scan();

        assertTrue(worker.reserveScan());

        assertTrue(worker.reserveRetryCheck());
        assertFalse(worker.reserveRetryCheck());

        worker.retryDue();

        assertTrue(worker.reserveRetryCheck());
    }

    @Test
    void disabledWorkerDoesNothing() {
        properties.setSchedulerEnabled(false);

        worker.scan();
        worker.retryDue();

        verifyNoInteractions(forecasts);
        verify(prices, never()).findForecastCandidates();
        verify(runs, never())
                .findDueRetries(any(), any(), anyInt());
    }

    @Test
    void disabledConfigurationDoesNotCreateSchedulerBeans() {
        try (var context =
                     new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource(
                            "disabled-forecast-test",
                            Map.of(
                                    "forecast.scheduler-enabled",
                                    "false")));

            context.register(
                    ForecastSchedulerConfiguration.class,
                    ForecastScheduler.class,
                    ForecastWorker.class);

            context.refresh();

            assertTrue(context.getBeansOfType(
                    ForecastScheduler.class).isEmpty());

            assertTrue(context.getBeansOfType(
                    ForecastWorker.class).isEmpty());

            assertFalse(context.containsBean(
                    ForecastSchedulerConfiguration.EXECUTOR_NAME));
        }
    }

    @Test
    void schedulerConfigurationRequiresExplicitPositiveIntervals() {
        var empty = new ForecastProperties();

        assertNull(empty.getSchedulerEnabled());
        assertNull(empty.getScanInterval());
        assertNull(empty.getRetryCheckInterval());

        assertThrows(
                IllegalArgumentException.class,
                empty::validateScheduling);

        properties.setRetryCheckInterval(Duration.ZERO);

        assertThrows(
                IllegalArgumentException.class,
                properties::validateScheduling);
    }

    private RegionalFoodPriceRepository.ForecastCandidate candidate(
            Long foodId,
            LocalDate month
    ) {
        var candidate = mock(
                RegionalFoodPriceRepository.ForecastCandidate.class);

        when(candidate.getRegionId()).thenReturn(6L);
        when(candidate.getFoodId()).thenReturn(foodId);
        when(candidate.getUnit()).thenReturn("KG");
        when(candidate.getLatestMonth()).thenReturn(month);

        return candidate;
    }

    private ForecastRun completed(LocalDate origin) {
        var run = new ForecastRun();
        run.setForecastOrigin(origin);
        run.setStatus(ForecastRunStatus.SUCCESS);
        return run;
    }

    private ForecastRun retryRun() {
        var run = mock(ForecastRun.class);

        var region = mock(
                com.thida.foodpriceforecasting.entity.Region.class);

        var food = mock(
                com.thida.foodpriceforecasting.entity.Food.class);

        when(region.getRegionId()).thenReturn(6L);
        when(food.getFoodId()).thenReturn(145L);
        when(run.getForecastRunId()).thenReturn(10L);
        when(run.getRegion()).thenReturn(region);
        when(run.getFood()).thenReturn(food);
        when(run.getUnit()).thenReturn("KG");
        when(run.getForecastOrigin()).thenReturn(ORIGIN);

        return run;
    }
}


package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.config.ForecastSchedulerConfiguration;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(ForecastSchedulerEventTest.TestConfig.class)
@TestPropertySource(properties = {
        "forecast.scheduler-enabled=true",
        "forecast.scan-interval=24h",
        "forecast.retry-check-interval=24h"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastSchedulerEventTest {

    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 11, 1);

    @Autowired private ForecastScheduler scheduler;
    @Autowired private MonitoringAggregationService aggregation;
    @Autowired private ForecastService forecasts;
    @Autowired private RegionalFoodPriceRepository prices;
    @Autowired private ForecastRunRepository runs;
    @Autowired private WfpFoodPriceRepository raw;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ThreadPoolTaskExecutor forecastExecutor;

    private final AtomicReference<LocalDate> month =
            new AtomicReference<>(ORIGIN);

    private final AtomicReference<ForecastRun> latest =
            new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        awaitIdle();

        reset(forecasts, prices, runs, raw);
        latest.set(null);
        month.set(ORIGIN);

        when(raw.findAll()).thenReturn(List.of());

        doReturn(List.of())
                .when(prices).findForecastCandidates();

        when(runs.findDueRetries(any(), any(), anyInt()))
                .thenReturn(List.of());

        scheduler.onApplicationReady();
        awaitIdle();

        clearInvocations(forecasts, prices, runs);

        var candidate = mock(
                RegionalFoodPriceRepository.ForecastCandidate.class);

        when(candidate.getRegionId()).thenReturn(6L);
        when(candidate.getFoodId()).thenReturn(145L);
        when(candidate.getUnit()).thenReturn("KG");
        when(candidate.getLatestMonth())
                .thenAnswer(invocation -> month.get());

        doReturn(List.of(candidate))
                .when(prices).findForecastCandidates();

        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                        6L, 145L, "KG"))
                .thenAnswer(invocation ->
                        Optional.ofNullable(latest.get()));

        doAnswer(invocation -> {
            ForecastRun run = completed(month.get());
            latest.set(run);
            return run;
        }).when(forecasts).execute(any());
    }

    @AfterEach
    void finishWork() throws Exception {
        awaitIdle();
    }

    @Test
    void monitoringCommitTriggersScanOnlyAfterCommit()
            throws Exception {
        var transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            aggregation.rebuild();
            verify(forecasts, never()).execute(any());
        });

        awaitIdle();

        verify(forecasts, times(1)).execute(any());
    }

    @Test
    void rolledBackMonitoringTransactionDoesNotTriggerScan()
            throws Exception {
        var transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            aggregation.rebuild();
            status.setRollbackOnly();
        });

        awaitIdle();

        verify(forecasts, never()).execute(any());
        verify(prices, never()).findForecastCandidates();
    }

    @Test
    void failedAggregationDoesNotTriggerScan()
            throws Exception {
        doThrow(new IllegalStateException(
                "Controlled import failure"))
                .when(raw).findAll();

        assertThrows(
                IllegalStateException.class,
                () -> aggregation.rebuild());

        awaitIdle();

        verify(forecasts, never()).execute(any());
    }

    @Test
    void monitoringDoesNotWaitForForecasting()
            throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        doAnswer(invocation -> {
            entered.countDown();

            assertTrue(release.await(5, TimeUnit.SECONDS));

            var run = completed(ORIGIN);
            latest.set(run);
            return run;
        }).when(forecasts).execute(any());

        try {
            assertTimeoutPreemptively(
                    Duration.ofSeconds(2),
                    () -> aggregation.rebuild());

            assertTrue(entered.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            awaitIdle();
        }
    }

    @Test
    void repeatedEventsDoNotGenerateDuplicateForecasts()
            throws Exception {
        aggregation.rebuild();
        aggregation.rebuild();
        aggregation.rebuild();

        awaitIdle();

        verify(forecasts, times(1)).execute(any());
    }

    @Test
    void updateDuringActiveScanGetsOneSequentialFollowUp()
            throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        AtomicInteger calls = new AtomicInteger();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximumActive = new AtomicInteger();

        doAnswer(invocation -> {
            int concurrent = active.incrementAndGet();

            maximumActive.accumulateAndGet(
                    concurrent, Math::max);

            LocalDate originAtStart = month.get();

            try {
                if (calls.incrementAndGet() == 1) {
                    entered.countDown();

                    assertTrue(
                            release.await(5, TimeUnit.SECONDS));
                }

                var run = completed(originAtStart);
                latest.set(run);
                return run;
            } finally {
                active.decrementAndGet();
            }
        }).when(forecasts).execute(any());

        try {
            aggregation.rebuild();

            assertTrue(entered.await(5, TimeUnit.SECONDS));

            month.set(ORIGIN.plusMonths(1));

            aggregation.rebuild();
            aggregation.rebuild();
            aggregation.rebuild();

            release.countDown();
            awaitIdle();

            verify(forecasts, times(2)).execute(any());
            verify(prices, times(2)).findForecastCandidates();

            assertEquals(1, maximumActive.get());

            assertEquals(
                    ORIGIN.plusMonths(1),
                    latest.get().getForecastOrigin());
        } finally {
            release.countDown();
        }
    }

    @Test
    void forecastingFailureDoesNotFailMonitoring()
            throws Exception {
        doThrow(new IllegalStateException(
                "Controlled forecast failure"))
                .when(forecasts).execute(any());

        assertDoesNotThrow(() -> aggregation.rebuild());

        awaitIdle();

        verify(forecasts).execute(any());
    }

    private ForecastRun completed(LocalDate origin) {
        var run = new ForecastRun();
        run.setForecastOrigin(origin);
        run.setStatus(ForecastRunStatus.SUCCESS);
        return run;
    }

    private void awaitIdle() throws Exception {
        forecastExecutor.submit(() -> {
        }).get(10, TimeUnit.SECONDS);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({
            ForecastSchedulerConfiguration.class,
            ForecastScheduler.class,
            ForecastWorker.class,
            MonitoringAggregationService.class
    })
    static class TestConfig {

        @Bean
        ForecastProperties forecastProperties() {
            var properties = new ForecastProperties();
            properties.setSchedulerEnabled(true);
            properties.setScanInterval(Duration.ofHours(24));
            properties.setRetryCheckInterval(Duration.ofHours(24));
            return properties;
        }

        @Bean("forecastPreparationClock")
        Clock forecastPreparationClock() {
            return Clock.fixed(
                    Instant.parse("2026-12-04T12:00:00Z"),
                    ZoneOffset.UTC);
        }

        @Bean
        DataSource dataSource() {
            return new EmbeddedDatabaseBuilder()
                    .generateUniqueName(true)
                    .setType(EmbeddedDatabaseType.H2)
                    .build();
        }

        @Bean
        PlatformTransactionManager transactionManager(
                DataSource dataSource
        ) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        ForecastService forecasts() {
            return mock(ForecastService.class);
        }

        @Bean
        RegionalFoodPriceRepository prices() {
            return mock(RegionalFoodPriceRepository.class);
        }

        @Bean
        ForecastRunRepository runs() {
            return mock(ForecastRunRepository.class);
        }

        @Bean
        WfpFoodPriceRepository raw() {
            return mock(WfpFoodPriceRepository.class);
        }

        @Bean
        SpikeDetectionRepository spikes() {
            return mock(SpikeDetectionRepository.class);
        }

        @Bean
        RepresentativePriceCalculator representativePrice() {
            return mock(RepresentativePriceCalculator.class);
        }

        @Bean
        SpikeCalculator spikeCalculator() {
            return mock(SpikeCalculator.class);
        }
    }
}


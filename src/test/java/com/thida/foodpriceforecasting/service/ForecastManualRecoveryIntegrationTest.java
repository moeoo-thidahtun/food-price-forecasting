package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.client.ForecastClient;
import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastPreparationConfiguration;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import com.thida.foodpriceforecasting.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/*
Explicit state-changing integration test.
Successful recovery results remain committed.

Stop the normal Spring Boot application before running this test.
Keep FastAPI running.

This regular Spring context does not publish ApplicationReadyEvent,
so ForecastService startup recovery is not executed.
 */
@SpringJUnitConfig(
        ForecastManualRecoveryIntegrationTest.RecoveryConfiguration.class
)
@TestPropertySource(
        locations = "file:src/main/resources/application.properties",
        properties = {
                "spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5432/food_price_forecasting}",
                "spring.datasource.driver-class-name=org.postgresql.Driver",

                "spring.jpa.hibernate.ddl-auto=none",
                "spring.jpa.properties.jakarta.persistence.schema-generation.database.action=none",
                "spring.jpa.properties.jakarta.persistence.schema-generation.scripts.action=none",
                "spring.sql.init.mode=never",
                "spring.flyway.enabled=false",
                "spring.liquibase.enabled=false",

                "spring.jpa.open-in-view=false",
                "spring.jpa.properties.hibernate.default_schema=public",
                "spring.datasource.hikari.schema=public",
                "spring.datasource.hikari.read-only=false",
                "spring.datasource.hikari.connection-init-sql=SET default_transaction_read_only = off",

                "forecast.scheduler-enabled=false",
                "monitoring.import.enabled=false",
                "wfp.enabled=false",
                "external.acled.enabled=false",
                "external.chirps.enabled=false",
                "external.rtfx.enabled=false"
        }
)
@EnabledIfSystemProperty(
        named = "forecast.manualRecovery",
        matches = "true"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastManualRecoveryIntegrationTest {

    private static final String DATABASE =
            "food_price_forecasting";

    private static final List<Long> ORIGINAL_RUN_IDS =
            List.of(1L, 2L, 3L);

    private static final Map<Long, ForecastPreparationSelection> EXPECTED =
            Map.of(
                    1L, new ForecastPreparationSelection(1L, 62L, "L"),
                    2L, new ForecastPreparationSelection(1L, 145L, "KG"),
                    3L, new ForecastPreparationSelection(1L, 163L, "KG"));

    @Autowired private ForecastService forecasts;
    @Autowired private ForecastRunRepository runs;
    @Autowired private ForecastResultRepository results;
    @Autowired private ExternalFactorForecastRepository externalForecasts;
    @Autowired private ForecastProperties properties;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void recoverOriginalFailedRunsSequentially() {
        assertEquals(
                DATABASE,
                jdbc.queryForObject(
                        "select current_database()", String.class));

        assertEquals(
                "public",
                jdbc.queryForObject(
                        "select current_schema()", String.class));

        assertEquals(
                "off",
                jdbc.queryForObject(
                        "show transaction_read_only", String.class));

        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive(),
                "Do not wrap this test in a transaction");

        assertEquals(
                0L,
                countStatus(ForecastRunStatus.RUNNING),
                "Stop other forecasting executions before manual recovery");

        System.out.println();
        System.out.println("=== Explicit manual forecast recovery ===");
        System.out.println("Database: " + DATABASE);
        System.out.println("FastAPI: " + properties.getBaseUrl());
        System.out.println(
                "Model revision: " + properties.getModelRevision());

        long runsBefore = runs.count();
        long resultsBefore = results.count();
        long successesBefore = countStatus(ForecastRunStatus.SUCCESS);
        long failuresBefore = countStatus(ForecastRunStatus.FAILED);

        printCounts("Before recovery");

        List<String> failures = new ArrayList<>();

        for (Long originalId : ORIGINAL_RUN_IDS) {
            Map<String, Object> originalSnapshot = null;
            ForecastRun recovered = null;
            String error = null;
            long started = System.nanoTime();

            try {
                ForecastRun original = runs.findById(originalId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Original run not found: " + originalId));

                var actualSelection = new ForecastPreparationSelection(
                        original.getRegion().getRegionId(),
                        original.getFood().getFoodId(),
                        original.getUnit());

                assertEquals(
                        EXPECTED.get(originalId),
                        actualSelection,
                        "Original run does not match the intended selection");

                assertEquals(
                        ForecastRunStatus.FAILED,
                        original.getStatus());

                assertFalse(original.isRetryable());
                assertNull(original.getNextRetryAt());
                assertNotNull(original.getFailedAt());
                assertNotNull(original.getRetryGroupId());

                assertEquals(
                        original.getModelRevision(),
                        properties.getModelRevision(),
                        "Use the same model revision as the original operation");

                originalSnapshot = jdbc.queryForMap(
                        "select * from public.forecast_run "
                                + "where forecast_run_id = ?",
                        originalId);

                recovered = forecasts.recover(originalId);
                error = recovered.getErrorMessage();

                assertEquals(
                        ForecastRunStatus.SUCCESS,
                        recovered.getStatus(),
                        error);

                assertNotEquals(
                        originalId,
                        recovered.getForecastRunId());

                assertEquals(
                        1,
                        recovered.getAttemptNumber(),
                        "Manual recovery should start a new retry group");

                assertNotEquals(
                        original.getRetryGroupId(),
                        recovered.getRetryGroupId());

                assertEquals(
                        original.getForecastOrigin(),
                        recovered.getForecastOrigin());

                ForecastRun persisted = runs.findById(
                        recovered.getForecastRunId()).orElseThrow();

                assertEquals(
                        ForecastRunStatus.SUCCESS,
                        persisted.getStatus());

                var monthlyResults = results.findForRun(
                        recovered.getForecastRunId());

                assertEquals(
                        Constants.FORECAST_HORIZON,
                        monthlyResults.size());

                for (int index = 0;
                     index < Constants.FORECAST_HORIZON;
                     index++) {
                    assertEquals(
                            recovered.getForecastOrigin()
                                    .plusMonths(index + 1L),
                            monthlyResults.get(index).getForecastMonth());
                }

            } catch (RuntimeException | AssertionError failure) {
                if (error == null || error.isBlank()) {
                    error = failure.getMessage();
                }

                failures.add(
                        "Original run " + originalId + ": "
                                + failure.getClass().getSimpleName()
                                + ": " + failure.getMessage());

            } finally {
                if (originalSnapshot != null) {
                    try {
                        assertEquals(
                                originalSnapshot,
                                jdbc.queryForMap(
                                        "select * from public.forecast_run "
                                                + "where forecast_run_id = ?",
                                        originalId),
                                "The original failed record must be preserved");

                    } catch (RuntimeException | AssertionError failure) {
                        failures.add(
                                "Original run " + originalId
                                        + " preservation check failed: "
                                        + failure.getMessage());
                    }
                }

                System.out.printf(
                        Locale.ROOT,
                        "Original run=%d | new run=%s | status=%s "
                                + "| duration=%.3f seconds | error=%s%n",
                        originalId,
                        recovered == null
                                ? "not returned"
                                : recovered.getForecastRunId(),
                        recovered == null
                                ? "ERROR"
                                : recovered.getStatus(),
                        (System.nanoTime() - started) / 1_000_000_000.0,
                        error);
            }
        }

        printCounts("After recovery");

        assertTrue(
                failures.isEmpty(),
                String.join(System.lineSeparator(), failures));

        assertEquals(
                runsBefore + ORIGINAL_RUN_IDS.size(),
                runs.count());

        assertEquals(
                successesBefore + ORIGINAL_RUN_IDS.size(),
                countStatus(ForecastRunStatus.SUCCESS));

        assertEquals(
                failuresBefore,
                countStatus(ForecastRunStatus.FAILED));

        assertEquals(
                0L,
                countStatus(ForecastRunStatus.RUNNING));

        assertEquals(
                resultsBefore
                        + (long) ORIGINAL_RUN_IDS.size()
                        * Constants.FORECAST_HORIZON,
                results.count());
    }

    private long countStatus(ForecastRunStatus status) {
        Long count = jdbc.queryForObject(
                "select count(*) from public.forecast_run where status = ?",
                Long.class,
                status.name());

        return count == null ? 0L : count;
    }

    private void printCounts(String label) {
        System.out.printf(
                Locale.ROOT,
                "%s: forecast_run=%d, SUCCESS=%d, FAILED=%d, RUNNING=%d, "
                        + "forecast_result=%d, external_factor_forecast=%d%n",
                label,
                runs.count(),
                countStatus(ForecastRunStatus.SUCCESS),
                countStatus(ForecastRunStatus.FAILED),
                countStatus(ForecastRunStatus.RUNNING),
                results.count(),
                externalForecasts.count());
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableConfigurationProperties(ForecastProperties.class)
    @EntityScan(basePackageClasses = RegionalFoodPrice.class)
    @EnableJpaRepositories(
            basePackageClasses = RegionalFoodPriceRepository.class)
    @Import({
            ForecastPreparationConfiguration.class,
            ForecastPreparationService.class,
            ForecastClient.class,
            ForecastService.class
    })
    static class RecoveryConfiguration {
    }
}



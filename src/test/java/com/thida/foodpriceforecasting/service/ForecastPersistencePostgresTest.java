package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.client.ForecastClient;
import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import com.thida.foodpriceforecasting.repository.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static com.thida.foodpriceforecasting.service.ForecastServiceTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=update",
        "monitoring.import.enabled=false",
        "wfp.enabled=false",
        "external.acled.enabled=false",
        "external.chirps.enabled=false",
        "external.rtfx.enabled=false"
})
@Import(ForecastPersistencePostgresTest.TestBeans.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastPersistencePostgresTest {

    private static final String DATABASE = "food_price_forecasting_test";
    private static final String SCHEMA = "forecast_execution_"
            + UUID.randomUUID().toString().replace("-", "");

    private static final Instant INITIAL_TIME =
            Instant.parse("2026-12-02T00:00:00Z");

    private static final AtomicReference<Instant> NOW =
            new AtomicReference<>(INITIAL_TIME);

    @Autowired private ForecastService service;
    @Autowired private ForecastRunRepository runs;
    @Autowired private ForecastResultRepository results;
    @Autowired private ExternalFactorForecastRepository externalForecasts;
    @Autowired private ForecastPreparationService preparation;
    @Autowired private ForecastClient client;
    @Autowired private ForecastProperties properties;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    private Long regionId;
    private ForecastPreparationRequest prepared;
    private ForecastPreparationSelection selection;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = "jdbc:postgresql://localhost:5432/"
                + DATABASE + "?currentSchema=" + SCHEMA;

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.hikari.jdbc-url", () -> url);

        registry.add("spring.datasource.username", () ->
                System.getenv().getOrDefault("DB_USERNAME", "postgres"));

        registry.add("spring.datasource.password", () -> {
            String password = System.getenv("DB_PASSWORD");
            if (password == null) {
                throw new IllegalStateException("DB_PASSWORD must be set");
            }
            return password;
        });

        registry.add(
                "spring.datasource.hikari.connection-init-sql",
                () -> "create schema if not exists " + SCHEMA);

        registry.add(
                "spring.jpa.properties.hibernate.default_schema",
                () -> SCHEMA);
    }

    @BeforeAll
    void applyReuseMigration() throws Exception {
        assertIsolatedDatabase();

        String script = Files.readString(Path.of(
                        "sql", "step_3_7_3_external_factor_reuse.sql"))
                .replace("public.", SCHEMA + ".")
                .replace(
                        "SET LOCAL search_path TO public;",
                        "SET LOCAL search_path TO " + SCHEMA + ";");

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            try {
                statement.execute(script);
            } catch (java.sql.SQLException exception) {
                try {
                    statement.execute("ROLLBACK");
                } catch (java.sql.SQLException rollbackFailure) {
                    exception.addSuppressed(rollbackFailure);
                }
                throw exception;
            }
        }
    }

    @BeforeEach
    void setUp() {
        assertIsolatedDatabase();

        jdbc.update("delete from external_factor_forecast");
        jdbc.update("delete from forecast_result");
        jdbc.update("delete from forecast_run");
        jdbc.update("delete from food");
        jdbc.update("delete from region");

        jdbc.execute("""
            create unique index if not exists uk_forecast_success_input
            on forecast_run (input_fingerprint)
            where status = 'SUCCESS' and input_fingerprint is not null
            """);

        regionId = jdbc.queryForObject("""
            insert into region (region_name)
            values ('Execution test region') returning region_id
            """, Long.class);

        jdbc.update("""
            insert into food (food_id, food_name, food_category)
            values (145, 'Execution test rice', 'Test')
            """);

        NOW.set(INITIAL_TIME);
        reset(preparation, client);

        prepared = request(
                regionId, new BigDecimal("1000.123456"), NOW.get());

        selection = new ForecastPreparationSelection(
                regionId, prepared.foodId(), prepared.unit());

        doAnswer(invocation -> prepared)
                .when(preparation).prepare(any());

        doAnswer(invocation -> {
            assertFalse(
                    TransactionSynchronizationManager
                            .isActualTransactionActive(),
                    "FastAPI must be called outside a transaction");
            return success(invocation.getArgument(0), false);
        }).when(client).generate(any());
    }

    @Test
    void savesCompleteResultsAndSkipsAnIdenticalSuccess() {
        ForecastRun first = service.execute(selection);
        ForecastRun duplicate = service.execute(selection);

        assertEquals(ForecastRunStatus.SUCCESS, first.getStatus());
        assertEquals(
                first.getForecastRunId(), duplicate.getForecastRunId());

        var rows = results.findForRun(first.getForecastRunId());
        assertEquals(Constants.FORECAST_HORIZON, rows.size());
        assertEquals(PRICE, rows.getFirst().getPredictedFoodPrice());
        assertEquals(1, runs.count());
        assertEquals(Constants.FORECAST_HORIZON, externalForecasts.count());

        assertEquals(
                first.getForecastRunId(),
                runs.findById(first.getForecastRunId()).orElseThrow()
                        .getExternalForecastRun().getForecastRunId());

        verify(client, times(1)).generate(any());
    }

    @Test
    void preservesPreviousSuccessWhenAnotherAttemptFails() {
        ForecastRun successful = service.execute(selection);

        prepared = request(regionId, new BigDecimal("1001"), NOW.get());

        doAnswer(invocation -> failed(invocation.getArgument(0)))
                .when(client).generate(any());

        ForecastRun failure = service.execute(selection);

        assertEquals(ForecastRunStatus.FAILED, failure.getStatus());
        assertFalse(failure.isRetryable());
        assertNull(failure.getNextRetryAt());
        assertTrue(results.findForRun(failure.getForecastRunId()).isEmpty());

        assertEquals(
                ForecastRunStatus.SUCCESS,
                runs.findById(successful.getForecastRunId())
                        .orElseThrow().getStatus());

        assertEquals(
                Constants.FORECAST_HORIZON,
                results.findForRun(successful.getForecastRunId()).size());

        assertEquals(
                Constants.FORECAST_HORIZON, externalForecasts.count());
    }

    @Test
    void databaseFailureAfterFirstInsertRollsBackAllResultRows() {
        String constraint = "ck_test_reject_second_forecast";
        String sequence = jdbc.queryForObject("""
            select pg_get_serial_sequence(
                'forecast_result', 'forecast_result_id')
            """, String.class);

        assertNotNull(sequence);
        long before = sequencePosition(sequence);

        doAnswer(invocation -> {
            var response = success(invocation.getArgument(0), false);
            assertEquals(Constants.FORECAST_HORIZON,
                    response.forecasts().size());

            for (var prediction : response.forecasts()) {
                assertTrue(prediction.foodPrice().signum() > 0);
                assertTrue(prediction.exchangeRate().signum() > 0);
                assertTrue(prediction.rainfallMm().signum() >= 0);
                assertTrue(prediction.conflictEvents().signum() >= 0);
            }
            return response;
        }).when(client).generate(any());

        jdbc.execute(
                "alter table forecast_result add constraint " + constraint
                        + " check (forecast_month <> date '"
                        + prepared.forecastMonths().get(1) + "')");

        try {
            ForecastRun run = service.execute(selection);

            assertEquals(ForecastRunStatus.FAILED, run.getStatus());
            assertFalse(run.isRetryable());
            assertTrue(results.findForRun(run.getForecastRunId()).isEmpty());
            assertEquals(0, externalForecasts.count());
            assertNull(run.getModelMetadata());
            assertTrue(
                    run.getErrorMessage().contains(constraint),
                    run.getErrorMessage());

            // The first insert succeeds and the second is rejected.
            assertEquals(before + 2, sequencePosition(sequence));
            verify(client, times(1)).generate(any());
        } finally {
            jdbc.execute(
                    "alter table forecast_result drop constraint "
                            + constraint);
        }
    }

    @Test
    void automaticBudgetSurvivesChangedInputsAndManualRecoveryStartsNewGroup() {
        doThrow(new ForecastClientException(
                "Connection refused",
                true,
                new ConnectException("Controlled failure")))
                .when(client).generate(any());

        ForecastRun first = service.execute(selection);

        assertTrue(first.isRetryable());
        assertEquals(
                INITIAL_TIME.plus(properties.getRetryDelay()),
                first.getNextRetryAt());

        assertThrows(IllegalStateException.class,
                () -> service.retry(first.getForecastRunId()));

        NOW.set(INITIAL_TIME.plus(properties.getRetryDelay()));
        prepared = request(regionId, new BigDecimal("1001"), NOW.get());
        ForecastRun second = service.retry(first.getForecastRunId());

        NOW.set(INITIAL_TIME.plus(
                properties.getRetryDelay().multipliedBy(2)));
        prepared = request(regionId, new BigDecimal("1002"), NOW.get());
        ForecastRun third = service.retry(second.getForecastRunId());

        assertEquals(2, second.getAttemptNumber());
        assertEquals(Constants.MAX_ATTEMPTS, third.getAttemptNumber());
        assertEquals(first.getRetryGroupId(), second.getRetryGroupId());
        assertEquals(first.getRetryGroupId(), third.getRetryGroupId());
        assertNotEquals(
                first.getInputFingerprint(), second.getInputFingerprint());
        assertNull(third.getNextRetryAt());

        assertThrows(IllegalStateException.class,
                () -> service.retry(third.getForecastRunId()));

        prepared = request(regionId, new BigDecimal("1003"), NOW.get());

        assertThrows(IllegalStateException.class,
                () -> service.execute(selection));

        assertEquals(Constants.MAX_ATTEMPTS, runs.count());
        verify(client, times(Constants.MAX_ATTEMPTS)).generate(any());

        doAnswer(invocation -> success(invocation.getArgument(0), false))
                .when(client).generate(any());

        ForecastRun recovered = service.recover(third.getForecastRunId());

        assertEquals(ForecastRunStatus.SUCCESS, recovered.getStatus());
        assertEquals(1, recovered.getAttemptNumber());
        assertNotEquals(
                third.getRetryGroupId(), recovered.getRetryGroupId());
        assertEquals(Constants.MAX_ATTEMPTS + 1, runs.count());

        verify(client, times(Constants.MAX_ATTEMPTS + 1)).generate(any());

        for (ForecastRun previous :
                new ForecastRun[]{first, second, third}) {
            assertEquals(
                    ForecastRunStatus.FAILED,
                    runs.findById(previous.getForecastRunId())
                            .orElseThrow().getStatus());
        }

        assertThrows(IllegalStateException.class,
                () -> service.retry(first.getForecastRunId()));
    }

    @Test
    void manualRecoveryCanImmediatelyRestartANonretryableFailure() {
        doThrow(new ForecastClientException(
                "Response timeout",
                false,
                new java.net.http.HttpTimeoutException(
                        "Controlled response timeout")))
                .when(client).generate(any());

        ForecastRun failed = service.execute(selection);

        assertFalse(failed.isRetryable());
        assertNull(failed.getNextRetryAt());

        assertThrows(IllegalStateException.class,
                () -> service.retry(failed.getForecastRunId()));

        doAnswer(invocation -> success(invocation.getArgument(0), false))
                .when(client).generate(any());

        ForecastRun recovered = service.recover(failed.getForecastRunId());

        assertEquals(ForecastRunStatus.SUCCESS, recovered.getStatus());
        assertEquals(1, recovered.getAttemptNumber());
        assertNotEquals(
                failed.getRetryGroupId(), recovered.getRetryGroupId());
        assertEquals(INITIAL_TIME, NOW.get());
        assertEquals(2, runs.count());
    }

    @Test
    void recoversInterruptedRunsWithoutOverwritingSuccess() {
        ForecastRun successful = service.execute(selection);
        prepared = request(regionId, new BigDecimal("1001"), NOW.get());

        doThrow(new ForecastClientException(
                "Controlled transport failure",
                false,
                new java.net.http.HttpTimeoutException("Timeout")))
                .when(client).generate(any());

        ForecastRun interrupted = service.execute(selection);

        jdbc.update("""
            update forecast_run
            set status = ?, failed_at = null, completed_at = null,
                error_message = null
            where forecast_run_id = ?
            """, ForecastRunStatus.RUNNING.name(),
                interrupted.getForecastRunId());

        assertEquals(1, service.recoverStaleRunningRuns());

        ForecastRun recovered = runs.findById(
                interrupted.getForecastRunId()).orElseThrow();

        assertEquals(ForecastRunStatus.FAILED, recovered.getStatus());
        assertFalse(recovered.isRetryable());
        assertNull(recovered.getNextRetryAt());

        assertThrows(IllegalStateException.class,
                () -> service.retry(recovered.getForecastRunId()));

        doAnswer(invocation -> success(invocation.getArgument(0), false))
                .when(client).generate(any());

        ForecastRun manual = service.recover(recovered.getForecastRunId());

        assertEquals(ForecastRunStatus.SUCCESS, manual.getStatus());
        assertEquals(1, manual.getAttemptNumber());
        assertNotEquals(
                recovered.getRetryGroupId(), manual.getRetryGroupId());

        assertEquals(
                ForecastRunStatus.SUCCESS,
                runs.findById(successful.getForecastRunId())
                        .orElseThrow().getStatus());
    }

    @Test
    void preventsOverlappingExecutions() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();

        doAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager
                    .isActualTransactionActive());
            entered.countDown();

            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test release timed out");
            }

            return success(invocation.getArgument(0), false);
        }).when(client).generate(any());

        Future<ForecastRun> first =
                executor.submit(() -> service.execute(selection));

        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));

            assertThrows(IllegalStateException.class,
                    () -> service.execute(selection));

            release.countDown();

            assertEquals(
                    ForecastRunStatus.SUCCESS,
                    first.get(10, TimeUnit.SECONDS).getStatus());

            verify(client, times(1)).generate(any());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void databaseRejectsDuplicateSuccessfulFingerprints() {
        ForecastRun first = service.execute(selection);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("""
                    insert into forecast_run (
                        request_id, region_id, food_id, unit,
                        training_start_month, training_end_month,
                        forecast_origin, prepared_at, data_age_months,
                        horizon, status, created_at, input_fingerprint,
                        model_revision, retry_group_id, attempt_number,
                        retryable
                    )
                    select ?, region_id, food_id, unit,
                        training_start_month, training_end_month,
                        forecast_origin, prepared_at, data_age_months,
                        horizon, status, created_at, input_fingerprint,
                        model_revision, ?, 1, false
                    from forecast_run where forecast_run_id = ?
                    """,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        first.getForecastRunId()));

        assertEquals(1, runs.count());
        assertEquals(
                Constants.FORECAST_HORIZON,
                results.findForRun(first.getForecastRunId()).size());
    }

    @Test
    void anotherFoodReusesOwnerAndKeepsCompleteSnapshots() {
        ForecastRun owner = service.execute(selection);
        useOtherFood();

        doAnswer(invocation -> {
            ForecastPreparationRequest outgoing = invocation.getArgument(0);
            assertNotNull(outgoing.reusableExternalForecast());
            assertFalse(TransactionSynchronizationManager
                    .isActualTransactionActive());
            return success(outgoing, false);
        }).when(client).generate(any());

        ForecastRun reused = service.execute(selection);

        assertEquals(ForecastRunStatus.SUCCESS, reused.getStatus());
        assertEquals(
                owner.getForecastRunId(),
                runs.findById(reused.getForecastRunId()).orElseThrow()
                        .getExternalForecastRun().getForecastRunId());

        assertEquals(
                owner.getExternalInputFingerprint(),
                reused.getExternalInputFingerprint());

        assertNotEquals(
                owner.getInputFingerprint(), reused.getInputFingerprint());

        assertEquals(Constants.FORECAST_HORIZON, externalForecasts.count());
        assertEquals(Constants.FORECAST_HORIZON * 2L, results.count());

        verify(client, times(2)).generate(any());
    }

    @Test
    void changedExternalHistoryCreatesANewOwner() {
        ForecastRun first = service.execute(selection);

        var history = new ArrayList<>(prepared.history());
        var row = history.getFirst();

        history.set(0, new ForecastHistoryMonth(
                row.month(),
                row.foodPrice(),
                row.rainfallMm().add(BigDecimal.ONE),
                row.conflictEvents(),
                row.exchangeRate()));

        prepared = copyPrepared(prepared.foodId(), history);

        doAnswer(invocation -> {
            ForecastPreparationRequest outgoing = invocation.getArgument(0);
            assertNull(outgoing.reusableExternalForecast());
            return success(outgoing, false);
        }).when(client).generate(any());

        ForecastRun second = service.execute(selection);

        assertEquals(ForecastRunStatus.SUCCESS, second.getStatus());
        assertNotEquals(
                first.getExternalInputFingerprint(),
                second.getExternalInputFingerprint());

        assertEquals(
                second.getForecastRunId(),
                runs.findById(second.getForecastRunId()).orElseThrow()
                        .getExternalForecastRun().getForecastRunId());

        assertEquals(
                Constants.FORECAST_HORIZON * 2L,
                externalForecasts.count());

        verify(client, times(2)).generate(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "missing_month", "wrong_month", "prediction", "metadata"
    })
    void corruptedOwnerFailsWithoutAnotherHttpCall(String problem) {
        ForecastRun owner = service.execute(selection);

        switch (problem) {
            case "missing_month" -> jdbc.update("""
                delete from external_factor_forecast
                where owner_run_id = ? and forecast_month = ?
                """, owner.getForecastRunId(),
                    prepared.forecastMonths().get(1));

            case "wrong_month" -> jdbc.update("""
                update external_factor_forecast
                set forecast_month = ?
                where owner_run_id = ? and forecast_month = ?
                """, prepared.forecastOrigin(),
                    owner.getForecastRunId(),
                    prepared.forecastMonths().getFirst());

            case "prediction" -> jdbc.update("""
                update external_factor_forecast
                set predicted_rainfall_mm = 1
                where owner_run_id = ?
                """, owner.getForecastRunId());

            case "metadata" -> jdbc.update("""
                update forecast_run set model_metadata = ?
                where forecast_run_id = ?
                """, "{broken", owner.getForecastRunId());

            default -> throw new IllegalArgumentException(problem);
        }

        useOtherFood();
        ForecastRun failure = service.execute(selection);

        assertEquals(ForecastRunStatus.FAILED, failure.getStatus());
        assertFalse(failure.isRetryable());
        assertTrue(
                failure.getErrorMessage().contains("incomplete or corrupted"),
                failure.getErrorMessage());

        assertTrue(results.findForRun(
                failure.getForecastRunId()).isEmpty());

        assertEquals(
                ForecastRunStatus.SUCCESS,
                runs.findById(owner.getForecastRunId())
                        .orElseThrow().getStatus());

        // The only call was the original owner operation.
        verify(client, times(1)).generate(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"prediction", "metadata"})
    void reusedResponseMismatchDoesNotSavePartialResults(String problem) {
        ForecastRun owner = service.execute(selection);
        useOtherFood();

        doAnswer(invocation -> {
            ForecastPreparationRequest outgoing = invocation.getArgument(0);
            var valid = success(outgoing, false);
            var predictions = new ArrayList<>(valid.forecasts());
            var models = valid.models();

            if ("prediction".equals(problem)) {
                var row = predictions.getFirst();
                predictions.set(0, new ForecastMonthPrediction(
                        row.month(),
                        row.foodPrice(),
                        row.rainfallMm().add(BigDecimal.ONE),
                        row.conflictEvents(),
                        row.exchangeRate()));
            } else {
                models = new ForecastModelInformation(
                        models.foodPrice(),
                        new ForecastModelDetails(
                                "Changed metadata",
                                models.rainfall().parameters()),
                        models.conflict(),
                        models.exchangeRate());
            }

            return new ForecastResponse(
                    valid.requestId(), valid.contractVersion(),
                    valid.regionId(), valid.foodId(),
                    valid.unit(), valid.currency(),
                    valid.forecastOrigin(), valid.horizon(),
                    valid.status(), valid.generatedAt(),
                    predictions, models, valid.errorMessage());
        }).when(client).generate(any());

        ForecastRun failure = service.execute(selection);

        assertEquals(ForecastRunStatus.FAILED, failure.getStatus());
        assertFalse(failure.isRetryable());
        assertTrue(results.findForRun(
                failure.getForecastRunId()).isEmpty());
        assertEquals(Constants.FORECAST_HORIZON, externalForecasts.count());

        assertEquals(
                ForecastRunStatus.SUCCESS,
                runs.findById(owner.getForecastRunId())
                        .orElseThrow().getStatus());

        verify(client, times(2)).generate(any());
    }

    @Test
    void externalInsertFailureRollsBackSnapshotsAndOwnership() {
        String constraint = "ck_test_reject_second_external";
        String sequence = jdbc.queryForObject("""
            select pg_get_serial_sequence(
                'external_factor_forecast',
                'external_factor_forecast_id')
            """, String.class);

        assertNotNull(sequence);
        long before = sequencePosition(sequence);

        jdbc.execute(
                "alter table external_factor_forecast add constraint "
                        + constraint
                        + " check (forecast_month <> date '"
                        + prepared.forecastMonths().get(1) + "')");

        try {
            ForecastRun failure = service.execute(selection);

            assertEquals(ForecastRunStatus.FAILED, failure.getStatus());
            assertFalse(failure.isRetryable());
            assertEquals(0, results.count());
            assertEquals(0, externalForecasts.count());
            assertNull(
                    runs.findById(failure.getForecastRunId())
                            .orElseThrow().getExternalForecastRun());

            assertTrue(
                    failure.getErrorMessage().contains(constraint),
                    failure.getErrorMessage());

            // First shared row inserted; PostgreSQL rejects the second.
            assertEquals(before + 2, sequencePosition(sequence));
            verify(client, times(1)).generate(any());
        } finally {
            jdbc.execute(
                    "alter table external_factor_forecast drop constraint "
                            + constraint);
        }
    }

    private void useOtherFood() {
        Long foodId = prepared.foodId() + 1;

        jdbc.update("""
            insert into food (food_id, food_name, food_category)
            values (?, 'Other execution test food', 'Test')
            """, foodId);

        prepared = copyPrepared(foodId, prepared.history());
        selection = new ForecastPreparationSelection(
                regionId, foodId, prepared.unit());
    }

    private ForecastPreparationRequest copyPrepared(
            Long foodId,
            java.util.List<ForecastHistoryMonth> history
    ) {
        return new ForecastPreparationRequest(
                UUID.randomUUID(),
                prepared.contractVersion(),
                regionId,
                foodId,
                prepared.unit(),
                prepared.currency(),
                NOW.get(),
                prepared.forecastOrigin(),
                prepared.horizon(),
                prepared.forecastMonths(),
                history,
                prepared.diagnostics());
    }

    private long sequencePosition(String sequence) {
        Long value = jdbc.queryForObject(
                "select case when is_called then last_value else 0 end from "
                        + sequence,
                Long.class);
        assertNotNull(value);
        return value;
    }

    private void assertIsolatedDatabase() {
        assertEquals(
                DATABASE,
                jdbc.queryForObject(
                        "select current_database()", String.class));

        assertEquals(
                SCHEMA,
                jdbc.queryForObject(
                        "select current_schema()", String.class));

        assertTrue(SCHEMA.matches("forecast_execution_[0-9a-f]+"));
    }

    @AfterAll
    void cleanup() {
        assertIsolatedDatabase();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {

        @Bean
        @Primary
        ForecastPreparationService executionPreparation() {
            return mock(ForecastPreparationService.class);
        }

        @Bean
        @Primary
        ForecastClient executionClient() {
            return mock(ForecastClient.class);
        }

        @Bean
        @Primary
        @Qualifier("forecastPreparationClock")
        Clock executionClock() {
            Clock clock = mock(Clock.class);

            when(clock.instant()).thenAnswer(invocation -> NOW.get());
            when(clock.getZone()).thenReturn(
                    ZoneId.of("America/Los_Angeles"));

            return clock;
        }
    }
}



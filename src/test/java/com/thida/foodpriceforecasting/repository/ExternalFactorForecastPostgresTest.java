package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=update",
        "monitoring.import.enabled=false",
        "wfp.enabled=false",
        "external.acled.enabled=false",
        "external.chirps.enabled=false",
        "external.rtfx.enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExternalFactorForecastPostgresTest {

    private static final String DATABASE =
            "food_price_forecasting_test";

    private static final String SCHEMA =
            "forecast_reuse_"
                    + UUID.randomUUID().toString().replace("-", "");

    private static final String FINGERPRINT =
            "a".repeat(Constants.FORECAST_FINGERPRINT_LENGTH);

    private static final BigDecimal EXCHANGE =
            new BigDecimal("2000.98765432109876543210987654321");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ForecastRunRepository runs;

    @Autowired
    private ExternalFactorForecastRepository externalForecasts;

    @Autowired
    private ForecastProperties properties;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private ForecastPreparationRequest request;
    private Long regionId;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = "jdbc:postgresql://localhost:5432/"
                + DATABASE + "?currentSchema=" + SCHEMA;

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.hikari.jdbc-url", () -> url);
        registry.add(
                "spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");

        registry.add(
                "spring.datasource.username",
                () -> System.getenv().getOrDefault(
                        "DB_USERNAME", "postgres"));

        registry.add("spring.datasource.password", () -> {
            String password = System.getenv("DB_PASSWORD");

            if (password == null) {
                throw new IllegalStateException(
                        "DB_PASSWORD must be set");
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
    void applyMigrationAndVerifyPreservation() throws Exception {
        assertIsolatedDatabase();

        request = JsonMapper.builder().build().readValue(
                Files.readString(Path.of(
                        "forecasting-service",
                        "tests",
                        "fixtures",
                        "step2-prepared-request.json")),
                ForecastPreparationRequest.class);

        seedSelection();

        Long legacyId = insertRun(ForecastRunStatus.FAILED, null);

        Map<String, Object> legacyBefore = jdbc.queryForMap(
                "select * from forecast_run where forecast_run_id = ?",
                legacyId);

        // Simulate the existing Step 3.7.2 index.
        jdbc.execute("""
            create unique index if not exists uk_forecast_success_input
            on forecast_run (input_fingerprint)
            where status = 'SUCCESS' and input_fingerprint is not null
            """);

        String oldIndex = indexDefinition("uk_forecast_success_input");

        // Hibernate does not create this partial unique index.
        assertNull(indexDefinition("uk_forecast_external_owner_input"));

        applyMigration();

        assertNotNull(
                indexDefinition("uk_forecast_external_owner_input"));

        assertEquals(
                oldIndex,
                indexDefinition("uk_forecast_success_input"));

        assertEquals(
                legacyBefore,
                jdbc.queryForMap(
                        "select * from forecast_run "
                                + "where forecast_run_id = ?",
                        legacyId));
    }

    @BeforeEach
    void setUp() {
        assertIsolatedDatabase();

        jdbc.update("delete from external_factor_forecast");
        jdbc.update("delete from forecast_result");
        jdbc.update("delete from forecast_run");
        jdbc.update("delete from food");
        jdbc.update("delete from region");

        seedSelection();
    }

    @Test
    void mapsCompleteOwnerAndPreservesNumericPrecision() {
        Long ownerId = createOwner(FINGERPRINT);

        var owner = runs.findExternalForecastOwner(
                FINGERPRINT,
                ForecastRunStatus.SUCCESS).orElseThrow();

        assertEquals(ownerId, owner.getForecastRunId());
        assertEquals(
                ownerId,
                owner.getExternalForecastRun().getForecastRunId());

        var rows = externalForecasts.findForOwner(ownerId);

        assertEquals(Constants.FORECAST_HORIZON, rows.size());

        for (int index = 0; index < rows.size(); index++) {
            assertEquals(
                    request.forecastMonths().get(index),
                    rows.get(index).getForecastMonth());

            assertEquals(
                    0,
                    EXCHANGE.compareTo(
                            rows.get(index).getPredictedExchangeRate()));
        }
    }

    @Test
    void anotherRunCanReferenceOwnerWithoutDuplicatingExternalRows() {
        Long ownerId = createOwner(FINGERPRINT);
        Long reusedId = insertRun(
                ForecastRunStatus.RUNNING,
                FINGERPRINT);

        jdbc.update("""
            update forecast_run
            set external_forecast_run_id = ?
            where forecast_run_id = ?
            """, ownerId, reusedId);

        var reused = runs.findById(reusedId).orElseThrow();

        assertEquals(
                ownerId,
                reused.getExternalForecastRun().getForecastRunId());

        assertEquals(
                Constants.FORECAST_HORIZON,
                externalForecasts.count());

        assertEquals(
                ownerId,
                runs.findExternalForecastOwner(
                                FINGERPRINT,
                                ForecastRunStatus.SUCCESS)
                        .orElseThrow().getForecastRunId());
    }

    @Test
    void incompleteOwnerIsNotReturned() {
        Long ownerId = createOwner(FINGERPRINT);

        jdbc.update("""
            delete from external_factor_forecast
            where owner_run_id = ? and forecast_month = ?
            """, ownerId, request.forecastMonths().get(1));

        assertTrue(
                runs.findExternalForecastOwner(
                        FINGERPRINT,
                        ForecastRunStatus.SUCCESS).isEmpty());
    }

    @Test
    void failedOwnerIsNotReturnedAsSuccessful() {
        Long ownerId = createOwner(FINGERPRINT);

        jdbc.update("""
            update forecast_run
            set status = ?
            where forecast_run_id = ?
            """, ForecastRunStatus.FAILED.name(), ownerId);

        assertTrue(
                runs.findExternalForecastOwner(
                        FINGERPRINT,
                        ForecastRunStatus.SUCCESS).isEmpty());
    }

    @Test
    void rejectsDuplicateOwnerMonth() {
        Long ownerId = createOwner(FINGERPRINT);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertExternal(
                        ownerId,
                        request.forecastMonths().getFirst(),
                        EXCHANGE));
    }

    @Test
    void rejectsInvalidExternalValues() {
        Long ownerId = createOwner(FINGERPRINT);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("""
                    update external_factor_forecast
                    set predicted_rainfall_mm = -1
                    where owner_run_id = ?
                    """, ownerId));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("""
                    update external_factor_forecast
                    set predicted_exchange_rate = 0
                    where owner_run_id = ?
                    """, ownerId));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("""
                    update external_factor_forecast
                    set predicted_conflict_events = 'NaN'::numeric
                    where owner_run_id = ?
                    """, ownerId));
    }

    @Test
    void partialIndexPreventsSecondSuccessfulOwner() {
        Long firstOwner = createOwner(FINGERPRINT);

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> createOwner(FINGERPRINT));

        assertTrue(
                exception.getMostSpecificCause().getMessage()
                        .contains("uk_forecast_external_owner_input"));

        assertEquals(
                firstOwner,
                runs.findExternalForecastOwner(
                                FINGERPRINT,
                                ForecastRunStatus.SUCCESS)
                        .orElseThrow().getForecastRunId());

        assertEquals(
                Constants.FORECAST_HORIZON,
                externalForecasts.count());
    }

    @Test
    void migrationCanBeAppliedAgainWithoutChangingIndexes()
            throws Exception {
        createOwner(FINGERPRINT);

        String oldIndex = indexDefinition("uk_forecast_success_input");
        String ownerIndex =
                indexDefinition("uk_forecast_external_owner_input");

        applyMigration();

        assertEquals(
                oldIndex,
                indexDefinition("uk_forecast_success_input"));

        assertEquals(
                ownerIndex,
                indexDefinition("uk_forecast_external_owner_input"));

        assertEquals(
                Constants.FORECAST_HORIZON,
                externalForecasts.count());
    }

    private void seedSelection() {
        regionId = jdbc.queryForObject("""
            insert into region (region_name)
            values ('External reuse test region')
            returning region_id
            """, Long.class);

        jdbc.update("""
            insert into food (food_id, food_name, food_category)
            values (?, 'External reuse test food', 'Test')
            """, request.foodId());
    }

    private Long insertRun(
            ForecastRunStatus status,
            String externalFingerprint
    ) {
        Timestamp now = Timestamp.from(Instant.now());

        return jdbc.queryForObject("""
            insert into forecast_run (
                request_id, region_id, food_id, unit,
                training_start_month, training_end_month,
                forecast_origin, prepared_at, data_age_months,
                horizon, status, created_at, model_revision,
                external_input_fingerprint, attempt_number, retryable
            )
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            returning forecast_run_id
            """,
                Long.class,
                UUID.randomUUID(),
                regionId,
                request.foodId(),
                request.unit(),
                request.diagnostics().trainingStartMonth(),
                request.diagnostics().trainingEndMonth(),
                request.forecastOrigin(),
                now,
                request.diagnostics().dataAgeMonths(),
                Constants.FORECAST_HORIZON,
                status.name(),
                now,
                properties.getModelRevision(),
                externalFingerprint,
                1,
                false);
    }

    private Long createOwner(String fingerprint) {
        TransactionTemplate transactions =
                new TransactionTemplate(transactionManager);

        return transactions.execute(status -> {
            Long ownerId = insertRun(
                    ForecastRunStatus.RUNNING,
                    fingerprint);

            for (var month : request.forecastMonths()) {
                insertExternal(ownerId, month, EXCHANGE);

                jdbc.update("""
                    insert into forecast_result (
                        forecast_run_id, forecast_month,
                        predicted_food_price, predicted_rainfall_mm,
                        predicted_conflict_events, predicted_exchange_rate
                    )
                    values (?, ?, ?, ?, ?, ?)
                    """,
                        ownerId,
                        month,
                        BigDecimal.ONE,
                        BigDecimal.ZERO,
                        new BigDecimal("2.5"),
                        EXCHANGE);
            }

            jdbc.update("""
                update forecast_run
                set status = ?,
                    external_forecast_run_id = forecast_run_id,
                    completed_at = ?
                where forecast_run_id = ?
                """,
                    ForecastRunStatus.SUCCESS.name(),
                    Timestamp.from(Instant.now()),
                    ownerId);

            return ownerId;
        });
    }

    private void insertExternal(
            Long ownerId,
            LocalDate month,
            BigDecimal exchangeRate
    ) {
        jdbc.update("""
            insert into external_factor_forecast (
                owner_run_id, forecast_month,
                predicted_rainfall_mm, predicted_conflict_events,
                predicted_exchange_rate
            )
            values (?, ?, ?, ?, ?)
            """,
                ownerId,
                month,
                BigDecimal.ZERO,
                new BigDecimal("2.5"),
                exchangeRate);
    }

    private String indexDefinition(String name) {
        var definitions = jdbc.queryForList("""
            select indexdef
            from pg_indexes
            where schemaname = ? and indexname = ?
            """, String.class, SCHEMA, name);

        return definitions.isEmpty() ? null : definitions.getFirst();
    }

    private void applyMigration() throws Exception {
        assertIsolatedDatabase();

        String script = Files.readString(Path.of(
                "sql",
                "step_3_7_3_external_factor_reuse.sql"));

        // Redirect only this script's public-schema references.
        // The generated schema name contains no user-provided SQL.
        script = script
                .replace("public.", SCHEMA + ".")
                .replace(
                        "SET LOCAL search_path TO public;",
                        "SET LOCAL search_path TO " + SCHEMA + ";");

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            try {
                statement.execute(script);
            } catch (SQLException exception) {
                try {
                    statement.execute("ROLLBACK");
                } catch (SQLException rollbackFailure) {
                    exception.addSuppressed(rollbackFailure);
                }
                throw exception;
            }
        }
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

        assertTrue(SCHEMA.matches("forecast_reuse_[0-9a-f]+"));
    }

    @AfterAll
    void cleanup() {
        assertIsolatedDatabase();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }
}

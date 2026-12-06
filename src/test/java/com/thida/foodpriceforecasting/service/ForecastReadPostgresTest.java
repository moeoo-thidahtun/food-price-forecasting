package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastAvailabilityStatus;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=update",
        "spring.jpa.open-in-view=false",
        "spring.sql.init.mode=never",
        "monitoring.import.enabled=false",
        "wfp.enabled=false",
        "external.acled.enabled=false",
        "external.chirps.enabled=false",
        "external.rtfx.enabled=false",
        "forecast.scheduler-enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastReadPostgresTest {

    private static final String DATABASE =
            "food_price_forecasting_test";

    private static final String SCHEMA =
            "forecast_read_"
                    + UUID.randomUUID().toString().replace("-", "");

    private static final Long FOOD_ID = 145L;
    private static final Long OTHER_FOOD_ID = 146L;
    private static final String UNIT = "KG";

    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 10, 1);

    private static final Instant COMPLETED =
            Instant.parse("2026-11-01T10:00:00Z");

    private static final BigDecimal FOOD_PRICE =
            new BigDecimal("1234.123456789012345678901");

    private static final BigDecimal RAINFALL =
            new BigDecimal("22.123456789");

    private static final BigDecimal CONFLICT =
            new BigDecimal("2.5");

    private static final BigDecimal EXCHANGE =
            new BigDecimal("2100.98765432109876543210987654321");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ForecastReadService service;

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

    @BeforeEach
    void setUp() {
        assertIsolatedDatabase();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    jdbc.update("delete from external_factor_forecast");
                    jdbc.update("delete from forecast_result");
                    jdbc.update("delete from forecast_run");
                    jdbc.update("delete from regional_food_price");
                    jdbc.update("delete from food");
                    jdbc.update("delete from region");
                });

        regionId = jdbc.queryForObject("""
            insert into region (region_name)
            values (?)
            returning region_id
            """, Long.class, "Forecast read test region");

        for (Long foodId : List.of(FOOD_ID, OTHER_FOOD_ID)) {
            jdbc.update("""
                insert into food (food_id, food_name, food_category)
                values (?, ?, ?)
                """,
                    foodId,
                    "Test food " + foodId,
                    "Test category");
        }

        insertActual(FOOD_ID, ORIGIN);
    }

    @AfterAll
    void cleanUpSchema() {
        assertIsolatedDatabase();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }

    @Test
    void retrievesAvailableForecastInChronologicalOrderAndPreservesPrecision() {
        createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.AVAILABLE,
                response.availabilityStatus());
        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(ORIGIN, response.latestActualMonth());
        assertEquals(COMPLETED, response.completedAt());
        assertEquals(
                0,
                new BigDecimal("1200.123456")
                        .compareTo(response.latestActualPrice()));
        assertEquals(
                Constants.FORECAST_HORIZON,
                response.forecasts().size());

        for (int index = 0;
             index < Constants.FORECAST_HORIZON;
             index++) {

            var prediction = response.forecasts().get(index);

            assertEquals(
                    ORIGIN.plusMonths(index + 1L),
                    prediction.month());

            assertEquals(
                    0,
                    FOOD_PRICE.add(BigDecimal.valueOf(index))
                            .compareTo(prediction.foodPrice()));

            assertEquals(0, EXCHANGE.compareTo(prediction.exchangeRate()));
            assertEquals(0, RAINFALL.compareTo(prediction.rainfallMm()));
            assertEquals(0, CONFLICT.compareTo(prediction.conflictEvents()));
        }
    }

    @Test
    void returnsUnavailableForCombinationWithInsufficientHistory() {
        // This combination has one observation and no successful run.
        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.UNAVAILABLE,
                response.availabilityStatus());
        assertEquals(ORIGIN, response.latestActualMonth());
        assertTrue(response.forecasts().isEmpty());
        assertNull(response.forecastOrigin());
        assertNull(response.completedAt());
    }

    @Test
    void returnsUnavailableForKnownSelectionWithoutObservations() {
        var response = service.latest(regionId, OTHER_FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.UNAVAILABLE,
                response.availabilityStatus());
        assertNull(response.latestActualMonth());
        assertNull(response.latestActualPrice());
        assertTrue(response.forecasts().isEmpty());
    }

    @Test
    void returnsUnavailableForNonblankUnitWithoutMatchingData() {
        var response = service.latest(regionId, FOOD_ID, "L");

        assertEquals(
                ForecastAvailabilityStatus.UNAVAILABLE,
                response.availabilityStatus());
        assertEquals("L", response.unit());
        assertNull(response.latestActualMonth());
        assertTrue(response.forecasts().isEmpty());
    }

    @Test
    void retainsOriginalPredictionsWhenANewerActualMonthExists() {
        createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        insertActual(FOOD_ID, ORIGIN.plusMonths(1));

        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.OUTDATED,
                response.availabilityStatus());
        assertEquals(ORIGIN.plusMonths(1), response.latestActualMonth());
        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(
                ORIGIN.plusMonths(1),
                response.forecasts().getFirst().month());
        assertEquals(
                Constants.FORECAST_HORIZON,
                response.forecasts().size());
    }

    @Test
    void newerFailedAndRunningAttemptsDoNotHideSuccessfulForecast() {
        createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        createAttempt(
                FOOD_ID,
                ORIGIN.plusMonths(1),
                ForecastRunStatus.FAILED);

        createAttempt(
                FOOD_ID,
                ORIGIN.plusMonths(2),
                ForecastRunStatus.RUNNING);

        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.AVAILABLE,
                response.availabilityStatus());
        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(0,
                FOOD_PRICE.compareTo(
                        response.forecasts().getFirst().foodPrice()));
    }

    @Test
    void choosesLatestOriginBeforeCompletionTime() {
        createSuccessfulRun(
                FOOD_ID,
                ORIGIN.minusMonths(1),
                COMPLETED.plusSeconds(60),
                null,
                new BigDecimal("900"));

        createSuccessfulRun(
                FOOD_ID,
                ORIGIN,
                COMPLETED,
                null,
                FOOD_PRICE);

        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(COMPLETED, response.completedAt());
    }

    @Test
    void choosesLatestCompletionThenHighestIdForSameOrigin() {
        Long ownerId = createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null,
                new BigDecimal("900"));

        createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED.plusSeconds(60),
                ownerId, new BigDecimal("1000"));

        createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED.plusSeconds(60),
                ownerId, FOOD_PRICE);

        var response = service.latest(regionId, FOOD_ID, UNIT);

        assertEquals(COMPLETED.plusSeconds(60), response.completedAt());
        assertEquals(
                0,
                FOOD_PRICE.compareTo(
                        response.forecasts().getFirst().foodPrice()));
    }

    @Test
    void retrievesSharedExternalPredictionsForAnotherFoodWithoutWriting() {
        Long ownerId = createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        insertActual(OTHER_FOOD_ID, ORIGIN);

        BigDecimal otherFoodPrice =
                new BigDecimal("4321.9876543210987654321");

        createSuccessfulRun(
                OTHER_FOOD_ID, ORIGIN, COMPLETED.plusSeconds(1),
                ownerId, otherFoodPrice);

        List<Long> before = counts();

        var response = service.latest(regionId, OTHER_FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.AVAILABLE,
                response.availabilityStatus());

        assertEquals(
                0,
                otherFoodPrice.compareTo(
                        response.forecasts().getFirst().foodPrice()));

        assertEquals(
                0,
                EXCHANGE.compareTo(
                        response.forecasts().getFirst().exchangeRate()));

        assertEquals(
                (long) Constants.FORECAST_HORIZON,
                count("external_factor_forecast"));

        assertEquals(before, counts());
    }

    @Test
    void rejectsMissingMiddleFoodPricePrediction() {
        Long runId = createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        jdbc.update("""
            delete from forecast_result
            where forecast_run_id = ? and forecast_month = ?
            """,
                runId,
                ORIGIN.plusMonths(2));

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(regionId, FOOD_ID, UNIT));
    }

    @Test
    void rejectsMissingMiddleExternalPrediction() {
        Long ownerId = createSuccessfulRun(
                FOOD_ID, ORIGIN, COMPLETED, null, FOOD_PRICE);

        jdbc.update("""
            delete from external_factor_forecast
            where owner_run_id = ? and forecast_month = ?
            """,
                ownerId,
                ORIGIN.plusMonths(2));

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(regionId, FOOD_ID, UNIT));
    }

    @Test
    void rejectsSuccessfulForecastLaterThanLatestActualObservation() {
        createSuccessfulRun(
                FOOD_ID, ORIGIN.plusMonths(1),
                COMPLETED, null, FOOD_PRICE);

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(regionId, FOOD_ID, UNIT));
    }

    @Test
    void rejectsSuccessfulForecastWithoutActualObservation() {
        createSuccessfulRun(
                OTHER_FOOD_ID, ORIGIN,
                COMPLETED, null, FOOD_PRICE);

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(regionId, OTHER_FOOD_ID, UNIT));
    }

    private Long createSuccessfulRun(
            Long foodId,
            LocalDate origin,
            Instant completedAt,
            Long existingOwnerId,
            BigDecimal firstFoodPrice) {

        return new TransactionTemplate(transactionManager)
                .execute(status -> {
                    Long runId = insertRun(foodId, origin);

                    Long ownerId = existingOwnerId == null
                            ? runId : existingOwnerId;

                    if (existingOwnerId != null) {
                        String ownerFingerprint = jdbc.queryForObject("""
                            select external_input_fingerprint
                            from forecast_run
                            where forecast_run_id = ?
                            """,
                                String.class,
                                existingOwnerId);

                        jdbc.update("""
                            update forecast_run
                            set external_input_fingerprint = ?
                            where forecast_run_id = ?
                            """,
                                ownerFingerprint,
                                runId);
                    }

                    // Insert in reverse order to verify query ordering.
                    for (int index = Constants.FORECAST_HORIZON - 1;
                         index >= 0;
                         index--) {

                        LocalDate month = origin.plusMonths(index + 1L);

                        jdbc.update("""
                            insert into forecast_result (
                                forecast_run_id,
                                forecast_month,
                                predicted_food_price,
                                predicted_rainfall_mm,
                                predicted_conflict_events,
                                predicted_exchange_rate
                            )
                            values (?, ?, ?, ?, ?, ?)
                            """,
                                runId,
                                month,
                                firstFoodPrice.add(BigDecimal.valueOf(index)),
                                RAINFALL,
                                CONFLICT,
                                EXCHANGE);

                        if (existingOwnerId == null) {
                            jdbc.update("""
                                insert into external_factor_forecast (
                                    owner_run_id,
                                    forecast_month,
                                    predicted_rainfall_mm,
                                    predicted_conflict_events,
                                    predicted_exchange_rate
                                )
                                values (?, ?, ?, ?, ?)
                                """,
                                    ownerId,
                                    month,
                                    RAINFALL,
                                    CONFLICT,
                                    EXCHANGE);
                        }
                    }

                    jdbc.update("""
                        update forecast_run
                        set status = ?,
                            completed_at = ?,
                            external_forecast_run_id = ?
                        where forecast_run_id = ?
                        """,
                            ForecastRunStatus.SUCCESS.name(),
                            Timestamp.from(completedAt),
                            ownerId,
                            runId);

                    return runId;
                });
    }

    private void createAttempt(
            Long foodId,
            LocalDate origin,
            ForecastRunStatus status) {

        Long runId = insertRun(foodId, origin);

        if (status == ForecastRunStatus.FAILED) {
            jdbc.update("""
                update forecast_run
                set status = ?,
                    failed_at = ?,
                    completed_at = ?,
                    error_message = ?
                where forecast_run_id = ?
                """,
                    status.name(),
                    Timestamp.from(COMPLETED),
                    Timestamp.from(COMPLETED),
                    "Test failure",
                    runId);
        }
    }

    private Long insertRun(Long foodId, LocalDate origin) {
        String fingerprint =
                UUID.randomUUID().toString()
                        .replace("-", "")
                        .repeat(2);

        assertEquals(
                Constants.FORECAST_FINGERPRINT_LENGTH,
                fingerprint.length());

        return jdbc.queryForObject("""
            insert into forecast_run (
                request_id,
                region_id,
                food_id,
                unit,
                training_start_month,
                training_end_month,
                forecast_origin,
                prepared_at,
                data_age_months,
                horizon,
                status,
                created_at,
                started_at,
                model_revision,
                attempt_number,
                retryable,
                external_input_fingerprint
            )
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            returning forecast_run_id
            """,
                Long.class,
                UUID.randomUUID(),
                regionId,
                foodId,
                UNIT,
                origin.minusMonths(
                        Constants.FORECAST_MIN_OBSERVED_MONTHS - 1L),
                origin,
                origin,
                Timestamp.from(COMPLETED.minusSeconds(10)),
                0,
                Constants.FORECAST_HORIZON,
                ForecastRunStatus.RUNNING.name(),
                Timestamp.from(COMPLETED.minusSeconds(10)),
                Timestamp.from(COMPLETED.minusSeconds(5)),
                "read-test",
                1,
                false,
                fingerprint);
    }

    private void insertActual(Long foodId, LocalDate month) {
        jdbc.update("""
            insert into regional_food_price (
                region_id,
                food_id,
                observation_month,
                representative_price,
                unit
            )
            values (?, ?, ?, ?, ?)
            """,
                regionId,
                foodId,
                month,
                new BigDecimal("1200.123456"),
                UNIT);
    }

    private List<Long> counts() {
        return List.of(
                count("forecast_run"),
                count("forecast_result"),
                count("external_factor_forecast"));
    }

    private long count(String table) {
        // Table names are fixed internal test values.
        return jdbc.queryForObject(
                "select count(*) from " + table,
                Long.class);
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

        assertTrue(SCHEMA.matches("forecast_read_[0-9a-f]{32}"));
    }
}

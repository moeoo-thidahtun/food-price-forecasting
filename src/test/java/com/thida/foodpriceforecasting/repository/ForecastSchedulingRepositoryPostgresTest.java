package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=update",
        "monitoring.import.enabled=false",
        "wfp.enabled=false",
        "external.acled.enabled=false",
        "external.chirps.enabled=false",
        "external.rtfx.enabled=false",
        "forecast.scheduler-enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastSchedulingRepositoryPostgresTest {

    private static final String DATABASE =
            "food_price_forecasting_test";

    private static final String SCHEMA =
            "forecast_scheduler_"
                    + UUID.randomUUID().toString().replace("-", "");

    private static final Instant NOW =
            Instant.parse("2026-12-04T12:00:00Z");

    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 11, 1);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ForecastRunRepository runs;
    @Autowired private RegionalFoodPriceRepository prices;

    private Long regionId;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = "jdbc:postgresql://localhost:5432/"
                + DATABASE + "?currentSchema=" + SCHEMA;

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.hikari.jdbc-url", () -> url);

        registry.add(
                "spring.datasource.username",
                () -> System.getenv().getOrDefault(
                        "DB_USERNAME", "postgres"));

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

    @BeforeEach
    void setUp() {
        assertIsolated();

        jdbc.update("delete from external_factor_forecast");
        jdbc.update("delete from forecast_result");
        jdbc.update("delete from forecast_run");
        jdbc.update("delete from regional_food_price");
        jdbc.update("delete from food");
        jdbc.update("delete from region");

        regionId = jdbc.queryForObject("""
            insert into region (region_name)
            values ('Scheduler test region') returning region_id
            """, Long.class);

        for (long foodId = 145; foodId <= 150; foodId++) {
            jdbc.update("""
                insert into food (food_id, food_name, food_category)
                values (?, ?, 'Test')
                """, foodId, "Scheduler test food " + foodId);
        }
    }

    @Test
    void candidatesKeepUnitsSeparateAndUseLatestObservedMonth() {
        insertPrice(145L, "KG", ORIGIN.minusMonths(1));
        insertPrice(145L, "KG", ORIGIN);
        insertPrice(145L, "L", ORIGIN.minusMonths(2));

        var candidates = prices.findForecastCandidates();

        assertEquals(2, candidates.size());

        var kg = candidates.stream()
                .filter(row -> "KG".equals(row.getUnit()))
                .findFirst().orElseThrow();

        var litre = candidates.stream()
                .filter(row -> "L".equals(row.getUnit()))
                .findFirst().orElseThrow();

        assertEquals(ORIGIN, kg.getLatestMonth());
        assertEquals(ORIGIN.minusMonths(2), litre.getLatestMonth());
    }

    @Test
    void querySelectsOnlyDueRetryableAttemptsWithinBudget() {
        Long due = insertAttempt(
                145L, ORIGIN, 1, true, NOW.minusSeconds(1));

        insertAttempt(
                146L, ORIGIN, 1, true, NOW.plusSeconds(60));

        insertAttempt(
                147L, ORIGIN, Constants.MAX_ATTEMPTS, true, null);

        insertAttempt(
                148L, ORIGIN, 1, false, null);

        var selected = runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS);

        assertEquals(1, selected.size());
        assertEquals(due, selected.getFirst().getForecastRunId());
    }

    @Test
    void newerAttemptAtSameOriginSupersedesOlderGroup() {
        insertAttempt(
                145L, ORIGIN, 1, true, NOW.minusSeconds(10));

        Long latest = insertAttempt(
                145L, ORIGIN, 1, true, NOW.minusSeconds(1));

        var selected = runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS);

        assertEquals(1, selected.size());
        assertEquals(latest, selected.getFirst().getForecastRunId());
    }

    @Test
    void newerOriginSupersedesOldPendingRetry() {
        Long older = insertAttempt(
                145L, ORIGIN, 1, true, NOW.minusSeconds(1));

        insertAttempt(
                145L, ORIGIN.plusMonths(1), 1, false, null);

        assertTrue(runs.findDueRetries(
                ForecastRunStatus.FAILED,
                NOW,
                Constants.MAX_ATTEMPTS).isEmpty());

        assertEquals(
                1,
                runs.clearSupersededRetries(
                        regionId, 145L, "KG", ORIGIN.plusMonths(1)));

        assertNull(
                runs.findById(older).orElseThrow().getNextRetryAt());

        assertEquals(
                ORIGIN.plusMonths(1),
                runs.findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
                                regionId, 145L, "KG")
                        .orElseThrow().getForecastOrigin());
    }

    private void insertPrice(
            Long foodId,
            String unit,
            LocalDate month
    ) {
        jdbc.update("""
            insert into regional_food_price (
                region_id, food_id, unit,
                observation_month, representative_price
            )
            values (?, ?, ?, ?, 1000)
            """, regionId, foodId, unit, month);
    }

    private Long insertAttempt(
            Long foodId,
            LocalDate origin,
            int attempt,
            boolean retryable,
            Instant nextRetry
    ) {
        String fingerprint = UUID.randomUUID().toString()
                .replace("-", "").repeat(2);

        return jdbc.queryForObject("""
            insert into forecast_run (
                request_id, region_id, food_id, unit,
                training_start_month, training_end_month,
                forecast_origin, prepared_at, data_age_months,
                horizon, status, created_at,
                input_fingerprint, model_revision,
                retry_group_id, attempt_number, retryable,
                failed_at, next_retry_at
            )
            values (?, ?, ?, 'KG', ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            returning forecast_run_id
            """,
                Long.class,
                UUID.randomUUID(),
                regionId,
                foodId,
                origin.minusMonths(
                        Constants.FORECAST_MIN_OBSERVED_MONTHS - 1L),
                origin,
                origin,
                Timestamp.from(NOW),
                Constants.FORECAST_HORIZON,
                ForecastRunStatus.FAILED.name(),
                Timestamp.from(NOW),
                fingerprint,
                "scheduler-test",
                UUID.randomUUID(),
                attempt,
                retryable,
                Timestamp.from(NOW.minusSeconds(3600)),
                nextRetry == null ? null : Timestamp.from(nextRetry));
    }

    private void assertIsolated() {
        assertEquals(
                DATABASE,
                jdbc.queryForObject(
                        "select current_database()", String.class));

        assertEquals(
                SCHEMA,
                jdbc.queryForObject(
                        "select current_schema()", String.class));

        assertTrue(SCHEMA.matches("forecast_scheduler_[0-9a-f]+"));
    }

    @AfterAll
    void cleanup() {
        assertIsolated();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }
}

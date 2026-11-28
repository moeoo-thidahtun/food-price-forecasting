package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.ForecastModelDetails;
import com.thida.foodpriceforecasting.dto.ForecastModelInformation;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.dto.ForecastResponse;
import com.thida.foodpriceforecasting.entity.ForecastResult;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.ForecastResultRepository;
import com.thida.foodpriceforecasting.repository.ForecastRunRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.aop.support.AopUtils;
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
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
@Import(ForecastPreparationPostgresTest.FixedClockConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class ForecastPreparationPostgresTest {
    private static final String DATABASE = "food_price_forecasting_rollback_test";
    private static final String SCHEMA =
            "forecast_preparation_" + UUID.randomUUID().toString().replace("-", "");

    private static final long FOOD_ID = 145L;
    private static final long OTHER_FOOD_ID = 62L;
    private static final String UNIT = "KG";

    private static final LocalDate FIRST_AVAILABLE = LocalDate.of(2015, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 10, 1);
    private static final LocalDate WINDOW_START = END.minusMonths(119);
    private static final LocalDate MISSING_TARGET = LocalDate.of(2025, 1, 1);

    private static final LocalDate MISSING_RAIN = WINDOW_START.plusMonths(5);
    private static final LocalDate MISSING_CONFLICT = WINDOW_START.plusMonths(6);
    private static final LocalDate MISSING_EXCHANGE = WINDOW_START.plusMonths(7);

    private static final Instant PREPARED_AT = Instant.parse("2026-11-22T20:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ForecastPreparationService service;

    @Autowired
    private RegionalFoodPriceRepository foodPrices;

    @Autowired
    private RegionRepository regions;

    @Autowired
    private FoodRepository foods;

    @Autowired
    private ForecastRunRepository runs;

    @Autowired
    private ForecastResultRepository results;

    @Autowired
    private ObjectMapper json;

    private Long regionId;
    private Long otherRegionId;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                "jdbc:postgresql://localhost:5432/" + DATABASE
                        + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.hikari.jdbc-url", () ->
                "jdbc:postgresql://localhost:5432/" + DATABASE + "?currentSchema=" + SCHEMA);

        registry.add("spring.datasource.username", () ->
                System.getenv().getOrDefault("DB_USERNAME", "postgres"));
        registry.add("spring.datasource.password", () -> {
            String password = System.getenv("DB_PASSWORD");
            if (password == null) {
                throw new IllegalStateException("DB_PASSWORD must be set");
            }
            return password;
        });
        registry.add("spring.datasource.hikari.connection-init-sql", () ->
                "create schema if not exists " + SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void seedIsolatedSchema() {
        assertIsolatedDatabase();

        // These statements operate only in this test's current schema.
        for (String table : List.of(
                "forecast_result",
                "forecast_run",
                "regional_food_price",
                "regional_monthly_rainfall",
                "regional_monthly_conflict",
                "regional_monthly_exchange_rate",
                "food",
                "region"
        )) {
            jdbc.update("delete from " + table);
        }

        regionId = jdbc.queryForObject("""
            insert into region (region_name) values (?)
            returning region_id
            """, Long.class, "Forecast test region");

        otherRegionId = jdbc.queryForObject("""
            insert into region (region_name) values (?)
            returning region_id
            """, Long.class, "Other test region");

        jdbc.update("""
            insert into food (food_id, food_name, food_category)
            values (?, ?, ?), (?, ?, ?)
            """,
                FOOD_ID, "Forecast test rice", "Test category",
                OTHER_FOOD_ID, "Other test food", "Test category");

        List<Object[]> targets = new ArrayList<>();
        List<Object[]> rainfall = new ArrayList<>();
        List<Object[]> conflict = new ArrayList<>();
        List<Object[]> exchange = new ArrayList<>();

        for (LocalDate month = FIRST_AVAILABLE;
             !month.isAfter(END);
             month = month.plusMonths(1)) {

            if (!month.equals(MISSING_TARGET)) {
                targets.add(new Object[]{
                        regionId, FOOD_ID, month, UNIT, new BigDecimal("1000")
                });
            }

            // Distractors verify that region, food, and unit filters are applied.
            targets.add(new Object[]{
                    otherRegionId, FOOD_ID, month, UNIT, new BigDecimal("9000")
            });
            targets.add(new Object[]{
                    regionId, OTHER_FOOD_ID, month, "L", new BigDecimal("8000")
            });

            BigDecimal rainValue = month.isBefore(WINDOW_START)
                    ? new BigDecimal("999999") : new BigDecimal("10");
            long conflictValue = month.isBefore(WINDOW_START) ? 999999L : 2L;
            BigDecimal exchangeValue = month.isBefore(WINDOW_START)
                    ? new BigDecimal("999999") : new BigDecimal("2000");

            if (!month.equals(MISSING_RAIN)) {
                rainfall.add(new Object[]{regionId, month, rainValue});
            }
            if (!month.equals(MISSING_CONFLICT)) {
                conflict.add(new Object[]{regionId, month, conflictValue, 0L});
            }
            if (!month.equals(MISSING_EXCHANGE)) {
                exchange.add(new Object[]{regionId, month, exchangeValue});
            }

            rainfall.add(new Object[]{otherRegionId, month, new BigDecimal("888888")});
            conflict.add(new Object[]{otherRegionId, month, 888888L, 0L});
            exchange.add(new Object[]{otherRegionId, month, new BigDecimal("888888")});
        }

        // Future external observations must be excluded from history and means.
        LocalDate futureMonth = END.plusMonths(1);
        rainfall.add(new Object[]{regionId, futureMonth, new BigDecimal("777777")});
        conflict.add(new Object[]{regionId, futureMonth, 777777L, 0L});
        exchange.add(new Object[]{regionId, futureMonth, new BigDecimal("777777")});

        jdbc.batchUpdate("""
            insert into regional_food_price
                (region_id, food_id, observation_month, unit, representative_price)
            values (?, ?, ?, ?, ?)
            """, targets);

        jdbc.batchUpdate("""
            insert into regional_monthly_rainfall
                (region_id, observation_month, total_rainfall_mm)
            values (?, ?, ?)
            """, rainfall);

        jdbc.batchUpdate("""
            insert into regional_monthly_conflict
                (region_id, observation_month, total_events, total_fatalities)
            values (?, ?, ?, ?)
            """, conflict);

        jdbc.batchUpdate("""
            insert into regional_monthly_exchange_rate
                (region_id, observation_month, average_exchange_rate)
            values (?, ?, ?)
            """, exchange);
    }

    @Test
    void preparesRealRepositoryDataWithBoundedMeansAndNoDatabaseChanges() {
        assertTrue(AopUtils.isAopProxy(service));
        var before = sourceSnapshot();

        var request = prepare();

        assertEquals(regionId, request.regionId());
        assertEquals(FOOD_ID, request.foodId());
        assertEquals(UNIT, request.unit());
        assertEquals("MMK", request.currency());
        assertEquals(PREPARED_AT, request.preparedAt());
        assertEquals(END, request.forecastOrigin());
        assertEquals(3, request.horizon());
        assertEquals(List.of(
                END.plusMonths(1), END.plusMonths(2), END.plusMonths(3)
        ), request.forecastMonths());

        var bounds = foodPrices.findForecastHistoryBounds(regionId, FOOD_ID, UNIT);
        assertEquals(FIRST_AVAILABLE, bounds.getFirstMonth());
        assertEquals(END, bounds.getLatestMonth());

        assertEquals(120, request.history().size());
        assertEquals(WINDOW_START, request.history().getFirst().month());
        assertEquals(END, request.history().getLast().month());

        int missingIndex = Math.toIntExact(
                ChronoUnit.MONTHS.between(WINDOW_START, MISSING_TARGET));

        for (int index = 0; index < request.history().size(); index++) {
            var row = request.history().get(index);
            assertEquals(WINDOW_START.plusMonths(index), row.month());

            if (index == missingIndex) {
                assertNull(row.foodPrice());
            } else {
                assertDecimal("1000", row.foodPrice());
            }

            assertDecimal("10", row.rainfallMm());
            assertDecimal("2", row.conflictEvents());
            assertDecimal("2000", row.exchangeRate());
        }

        var diagnostics = request.diagnostics();
        assertEquals(119, diagnostics.observedFoodPriceCount());
        assertEquals(1, diagnostics.missingFoodPriceCount());
        assertEquals(1, diagnostics.longestConsecutiveMissingGap());
        assertEquals(1, diagnostics.dataAgeMonths());

        assertEquals(119, diagnostics.rainfall().observedCount());
        assertEquals(1, diagnostics.rainfall().imputedCount());
        assertDecimal("10", diagnostics.rainfall().observedMean());

        assertEquals(119, diagnostics.conflict().observedCount());
        assertEquals(1, diagnostics.conflict().imputedCount());
        assertDecimal("2", diagnostics.conflict().observedMean());

        assertEquals(119, diagnostics.exchangeRate().observedCount());
        assertEquals(1, diagnostics.exchangeRate().imputedCount());
        assertDecimal("2000", diagnostics.exchangeRate().observedMean());

        assertEquals(before, sourceSnapshot());
        assertEquals(0L, runs.count());
        assertEquals(0L, results.count());
    }

    @Test
    void serializesMissingTargetAsExplicitJsonNullAndRoundTripsRequest() throws Exception {
        var request = prepare();
        String encoded = json.writeValueAsString(request);
        var tree = json.readTree(encoded);

        assertEquals("1.0", tree.get("contractVersion").asText());
        assertEquals(regionId.longValue(), tree.get("regionId").asLong());
        assertEquals("2026-10-01", tree.get("forecastOrigin").asText());
        assertEquals("2026-11-01", tree.get("forecastMonths").get(0).asText());
        assertEquals(120, tree.get("history").size());

        int index = Math.toIntExact(
                ChronoUnit.MONTHS.between(WINDOW_START, MISSING_TARGET));
        var missing = tree.get("history").get(index);

        assertEquals("2025-01-01", missing.get("month").asText());
        assertTrue(missing.has("foodPrice"));
        assertTrue(missing.get("foodPrice").isNull());
        assertEquals(1, tree.get("diagnostics").get("missingFoodPriceCount").asInt());

        var decoded = json.readValue(encoded, ForecastPreparationRequest.class);
        assertEquals(request.requestId(), decoded.requestId());
        assertEquals(request.forecastMonths(), decoded.forecastMonths());
        assertNull(decoded.history().get(index).foodPrice());
    }

    @Test
    void roundTripsSuccessfulAndFailedResponseContracts() throws Exception {
        var model = new ForecastModelDetails(
                "Illustrative test model", Map.of("order", "(1,0,0)"));
        var models = new ForecastModelInformation(model, model, model, model);

        List<ForecastMonthPrediction> predictions = new ArrayList<>();
        for (int step = 1; step <= 3; step++) {
            predictions.add(new ForecastMonthPrediction(
                    END.plusMonths(step),
                    new BigDecimal("1100"),
                    new BigDecimal("10"),
                    new BigDecimal("2.5"),
                    new BigDecimal("2000")
            ));
        }

        UUID requestId = UUID.randomUUID();
        var success = new ForecastResponse(
                requestId, "1.0", regionId, FOOD_ID, UNIT, "MMK", END, 3,
                ForecastRunStatus.SUCCESS, PREPARED_AT, predictions, models, null
        );

        var decodedSuccess = json.readValue(
                json.writeValueAsString(success), ForecastResponse.class);

        assertEquals(success, decodedSuccess);
        assertEquals(3, decodedSuccess.forecasts().size());

        var failure = new ForecastResponse(
                requestId, "1.0", regionId, FOOD_ID, UNIT, "MMK", END, 3,
                ForecastRunStatus.FAILED, PREPARED_AT, List.of(),
                null, "Illustrative test failure"
        );

        var decodedFailure = json.readValue(
                json.writeValueAsString(failure), ForecastResponse.class);

        assertEquals(failure, decodedFailure);
        assertTrue(decodedFailure.forecasts().isEmpty());
    }

    @Test
    void rejectsInsufficientActualHistoryUsingRealQueries() {
        // Keep 36 calendar months, including the missing January 2025,
        // leaving exactly 35 actual observations.
        LocalDate retainedStart = END.minusMonths(35);

        jdbc.update("""
        delete from regional_food_price
        where region_id = ? and food_id = ? and unit = ?
          and observation_month < ?
        """, regionId, FOOD_ID, UNIT, retainedStart);

        Long actualCount = jdbc.queryForObject("""
        select count(*)
        from regional_food_price
        where region_id = ? and food_id = ? and unit = ?
        """, Long.class, regionId, FOOD_ID, UNIT);

        assertEquals(35L, actualCount.longValue());

        var before = sourceSnapshot();
        var error = assertThrows(ValidationException.class, this::prepare);

        assertTrue(
                error.getMessage().contains("found 35"),
                error::getMessage
        );
        assertTrue(
                error.getMessage().contains("at least 36"),
                error::getMessage
        );
        assertEquals(before, sourceSnapshot());
    }

    @Test
    void repositoriesPersistRunsAndReturnMonthlyResultsChronologically() {
        ForecastRun run = runs.saveAndFlush(newRun());

        assertEquals(
                run.getForecastRunId(),
                runs.findByRequestId(run.getRequestId()).orElseThrow().getForecastRunId()
        );

        // Insert in reverse chronological order to exercise the query ordering.
        for (int step = 3; step >= 1; step--) {
            var result = new ForecastResult();
            result.setForecastRun(run);
            result.setForecastMonth(END.plusMonths(step));
            result.setPredictedFoodPrice(new BigDecimal("1100"));
            result.setPredictedRainfallMm(new BigDecimal("10"));
            result.setPredictedConflictEvents(new BigDecimal("2.5"));
            result.setPredictedExchangeRate(new BigDecimal("2000"));
            results.saveAndFlush(result);
        }

        var stored = results.findForRun(run.getForecastRunId());

        assertEquals(3, stored.size());
        assertEquals(END.plusMonths(1), stored.get(0).getForecastMonth());
        assertEquals(END.plusMonths(2), stored.get(1).getForecastMonth());
        assertEquals(END.plusMonths(3), stored.get(2).getForecastMonth());
        assertDecimal("2.5", stored.getFirst().getPredictedConflictEvents());
    }

    @Test
    void postgresEnforcesForecastRunConstraints() {
        ForecastRun run = runs.saveAndFlush(newRun());
        Long id = run.getForecastRunId();

        assertSqlState("23505", () -> {
            ForecastRun duplicate = newRun();
            duplicate.setRequestId(run.getRequestId());
            runs.saveAndFlush(duplicate);
        });

        assertSqlState("23514", () ->
                jdbc.update("update forecast_run set horizon = 2 where forecast_run_id = ?", id));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_run set data_age_months = -1
                    where forecast_run_id = ?
                    """, id));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_run set training_start_month = ?
                    where forecast_run_id = ?
                    """, END.minusMonths(120), id));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_run set training_start_month = ?
                    where forecast_run_id = ?
                    """, END.plusMonths(1), id));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_run set forecast_origin = ?
                    where forecast_run_id = ?
                    """, END.minusMonths(1), id));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_run set status = 'UNKNOWN'
                    where forecast_run_id = ?
                    """, id));

        assertSqlState("23503", () ->
                jdbc.update("""
                    update forecast_run set region_id = -1
                    where forecast_run_id = ?
                    """, id));

        assertSqlState("23503", () ->
                jdbc.update("""
                    update forecast_run set food_id = -1
                    where forecast_run_id = ?
                    """, id));

        assertSqlState("23502", () ->
                jdbc.update("""
                    update forecast_run set unit = null
                    where forecast_run_id = ?
                    """, id));
    }

    @Test
    void postgresEnforcesForecastResultConstraints() {
        Long runId = runs.saveAndFlush(newRun()).getForecastRunId();
        LocalDate forecastMonth = END.plusMonths(1);

        insertResult(runId, forecastMonth);

        assertSqlState("23505", () -> insertResult(runId, forecastMonth));
        assertSqlState("23503", () -> insertResult(-1L, forecastMonth));

        assertSqlState("23514", () ->
                jdbc.update("""
                    update forecast_result set forecast_month = ?
                    where forecast_run_id = ?
                    """, forecastMonth.plusDays(1), runId));

        for (String column : List.of(
                "predicted_food_price",
                "predicted_rainfall_mm",
                "predicted_conflict_events",
                "predicted_exchange_rate"
        )) {
            assertSqlState("23514", () ->
                    jdbc.update("update forecast_result set " + column
                            + " = -1 where forecast_run_id = ?", runId));

            assertSqlState("23514", () ->
                    jdbc.update("update forecast_result set " + column
                            + " = 'NaN'::numeric where forecast_run_id = ?", runId));

            assertSqlState("23514", () ->
                    jdbc.update("update forecast_result set " + column
                            + " = 'Infinity'::numeric where forecast_run_id = ?", runId));

            assertSqlState("23502", () ->
                    jdbc.update("update forecast_result set " + column
                            + " = null where forecast_run_id = ?", runId));
        }
    }

    @AfterAll
    void dropTestSchema() {
        assertIsolatedDatabase();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }

    private ForecastPreparationRequest prepare() {
        return service.prepare(
                new ForecastPreparationSelection(regionId, FOOD_ID, null));
    }

    private ForecastRun newRun() {
        var run = new ForecastRun();
        run.setRequestId(UUID.randomUUID());
        run.setRegion(regions.findById(regionId).orElseThrow());
        run.setFood(foods.findById(FOOD_ID).orElseThrow());
        run.setUnit(UNIT);
        run.setTrainingStartMonth(WINDOW_START);
        run.setTrainingEndMonth(END);
        run.setForecastOrigin(END);
        run.setPreparedAt(PREPARED_AT);
        run.setDataAgeMonths(1);
        run.setHorizon(3);
        run.setStatus(ForecastRunStatus.PREPARED);
        run.setCreatedAt(PREPARED_AT);
        return run;
    }

    private void insertResult(Long runId, LocalDate month) {
        jdbc.update("""
            insert into forecast_result
                (forecast_run_id, forecast_month, predicted_food_price,
                 predicted_rainfall_mm, predicted_conflict_events, predicted_exchange_rate)
            values (?, ?, 1100, 10, 2.5, 2000)
            """, runId, month);
    }

    private Map<String, List<Map<String, Object>>> sourceSnapshot() {
        Map<String, List<Map<String, Object>>> snapshot = new LinkedHashMap<>();
        snapshot.put("prices", jdbc.queryForList("""
            select * from regional_food_price order by regional_price_id
            """));
        snapshot.put("rainfall", jdbc.queryForList("""
            select * from regional_monthly_rainfall order by monthly_rainfall_id
            """));
        snapshot.put("conflict", jdbc.queryForList("""
            select * from regional_monthly_conflict order by regional_conflict_id
            """));
        snapshot.put("exchange", jdbc.queryForList("""
            select * from regional_monthly_exchange_rate order by monthly_exchange_rate_id
            """));
        return snapshot;
    }

    private void assertIsolatedDatabase() {
        assertEquals(DATABASE, jdbc.queryForObject("select current_database()", String.class));
        assertEquals(SCHEMA, jdbc.queryForObject("select current_schema()", String.class));
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    private static void assertSqlState(String expectedState, Runnable operation) {
        var error = assertThrows(
                DataIntegrityViolationException.class,
                () -> operation.run()
        );

        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && expectedState.equals(sql.getSQLState())) {
                return;
            }
        }

        fail("Expected PostgreSQL SQLSTATE " + expectedState, error);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        @Qualifier("forecastPreparationClock")
        Clock fixedForecastPreparationClock() {
            return Clock.fixed(
                    PREPARED_AT,
                    ZoneId.of("America/Los_Angeles")
            );
        }
    }
}

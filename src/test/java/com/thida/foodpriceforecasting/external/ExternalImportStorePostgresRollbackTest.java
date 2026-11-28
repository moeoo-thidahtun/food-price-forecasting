package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.common.MonitoringRegionPcode;
import com.thida.foodpriceforecasting.external.ExternalSource.Id;
import com.thida.foodpriceforecasting.external.ExternalSource.Release;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
tested db transaction-rollback when ACLED import fails halfway through
 */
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
public class ExternalImportStorePostgresRollbackTest {
    private static final String DATABASE = "food_price_forecasting_rollback_test";
    private static final String SCHEMA = "acled_rollback_" + UUID.randomUUID().toString().replace("-", "");
    private static final String REJECTED_RESOURCE = "acled-rejected-revision";
    private static final String CONSTRAINT = "ck_test_reject_acled_success";

    private static final LocalDate MONTH = LocalDate.of(2021, 2, 1);
    private static final String DISTRICT_PCODE = "MMR013001";

    @Autowired
    private ExternalImportStore store;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        // Use a fixed database name and a fresh schema for every test run.
        registry.add("spring.datasource.url", () ->
                "jdbc:postgresql://localhost:5432/" + DATABASE + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.hikari.jdbc-url", () ->
                "jdbc:postgresql://localhost:5432/" + DATABASE + "?currentSchema=" + SCHEMA);

        registry.add("spring.datasource.username", () ->
                System.getenv().getOrDefault("DB_USERNAME", "postgres"));
        registry.add("spring.datasource.password", () ->
                System.getenv().getOrDefault("DB_PASSWORD", ""));
        registry.add("spring.datasource.hikari.connection-init-sql", () ->
                "create schema if not exists " + SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    // Let each Spring-managed store call commit or roll back its own transaction.
    @Test
    void acledRevisionRollsBackWhenSuccessHistoryViolatesConstraint() {
        assertIsolatedDatabase();

        for (MonitoringRegionPcode mapping : MonitoringRegionPcode.values()) {
            jdbc.update("insert into region (region_name) values (?)", mapping.getRegionName());
        }

        UUID initialRun = UUID.randomUUID();
        var initial = store.commit(
                Id.ACLED, initialRun, Instant.now(), release("acled-initial"),
                null, observations(10, 5), null
        ).orElseThrow();

        assertEquals(1L, initial.observations());
        assertEquals(1L, initial.aggregates());
        var previous = store.latest(Id.ACLED).orElseThrow();
        assertEquals(initialRun, previous.getRunId());

        List<Map<String, Object>> originalObservations = observationsInDatabase();
        List<Map<String, Object>> originalAggregates = aggregatesInDatabase();
        assertEquals(10L, originalObservations.getFirst().get("events"));
        assertEquals(5L, originalObservations.getFirst().get("fatalities"));
        assertEquals(10L, originalAggregates.getFirst().get("total_events"));
        assertEquals(5L, originalAggregates.getFirst().get("total_fatalities"));

        // Reject only the revision's success row. The store writes it after
        // applying the observation UPSERT and rebuilding the monthly aggregate.
        jdbc.execute("""
            alter table external_import_history
            add constraint %s check (not success or resource_id <> '%s')
            """.formatted(CONSTRAINT, REJECTED_RESOURCE));

        UUID failedRun = UUID.randomUUID();
        Instant attemptedAt = Instant.now();
        Release rejected = release(REJECTED_RESOURCE);

        var failure = assertThrows(DataIntegrityViolationException.class, () ->
                store.commit(Id.ACLED, failedRun, attemptedAt, rejected,
                        null, observations(99, 42), previous.getId()));

        assertTrue(hasCheckViolation(failure), failure::toString);
        assertEquals(originalObservations, observationsInDatabase());
        assertEquals(originalAggregates, aggregatesInDatabase());
        assertEquals(previous.getId(), store.latest(Id.ACLED).orElseThrow().getId());
        assertEquals(0L, historyCount(failedRun));

        store.failure(Id.ACLED, failedRun, attemptedAt, rejected, null, failure);

        assertEquals(1L, historyCount(failedRun));
        Map<String, Object> failedHistory = jdbc.queryForMap("""
            select source, resource_id, success, error_message
            from external_import_history
            where run_id = ?
            """, failedRun);

        assertEquals("ACLED", failedHistory.get("source"));
        assertEquals(REJECTED_RESOURCE, failedHistory.get("resource_id"));
        assertEquals(Boolean.FALSE, failedHistory.get("success"));
        assertFalse(((String) failedHistory.get("error_message")).isBlank());
        assertEquals(previous.getId(), store.latest(Id.ACLED).orElseThrow().getId());
        assertEquals(originalObservations, observationsInDatabase());
        assertEquals(originalAggregates, aggregatesInDatabase());
    }

    @AfterAll
    void dropTestSchema() {
        assertIsolatedDatabase();
        jdbc.execute("drop schema " + SCHEMA + " cascade");
    }

    private void assertIsolatedDatabase() {
        assertEquals(DATABASE, jdbc.queryForObject("select current_database()", String.class));
        assertEquals(SCHEMA, jdbc.queryForObject("select current_schema()", String.class));
    }

    private List<Map<String, Object>> observationsInDatabase() {
        return jdbc.queryForList("""
            select * from conflict_observation order by conflict_observation_id
            """);
    }

    private List<Map<String, Object>> aggregatesInDatabase() {
        return jdbc.queryForList("""
            select * from regional_monthly_conflict order by regional_conflict_id
            """);
    }

    private long historyCount(UUID runId) {
        return jdbc.queryForObject("""
            select count(*) from external_import_history where run_id = ?
            """, Long.class, runId);
    }

    private static Release release(String resourceId) {
        return new Release(
                "acled-test-dataset", resourceId, "acled-test.xlsx", null, resourceId, null);
    }

    private static List<Object[]> observations(long events, long fatalities) {
        return List.<Object[]>of(new Object[]{
                null, "MMR013", "Yangon", DISTRICT_PCODE, "Yangon district",
                MONTH, events, fatalities
        });
    }

    private static boolean hasCheckViolation(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && "23514".equals(sql.getSQLState())
                    && sql.getMessage().contains(CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }
}

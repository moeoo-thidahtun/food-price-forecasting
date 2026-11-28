package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.common.MonitoringRegionPcode;
import com.thida.foodpriceforecasting.external.ExternalSource.Id;
import com.thida.foodpriceforecasting.external.ExternalSource.Release;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
update historical ACLED DATA when the source publishes corrected data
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
public class ExternalImportStoreRevisionTest {
    private static final String DATABASE = "food_price_forecasting_rollback_test";
    private static final String SCHEMA =
            "acled_revision_" + UUID.randomUUID().toString().replace("-", "");

    private static final LocalDate MONTH = LocalDate.of(2021, 2, 1);
    private static final String DISTRICT_PCODE = "MMR013001";

    @Autowired
    private ExternalImportStore store;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                "jdbc:postgresql://localhost:5432/" + DATABASE + "?currentSchema=" + SCHEMA);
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

    // Each call uses its own transaction through the Spring-managed store.
    @Test
    void newerAcledRevisionUpdatesExistingObservationAndMonthlyAggregate() {
        assertIsolatedDatabase();

        for (MonitoringRegionPcode mapping : MonitoringRegionPcode.values()) {
            jdbc.update("insert into region (region_name) values (?)", mapping.getRegionName());
        }

        UUID initialRun = UUID.randomUUID();
        Release initialRelease = release("2026-11-04T06:37:37Z");
        var initialCounts = store.commit(
                Id.ACLED, initialRun, Instant.now(), initialRelease,
                null, observations(10, 5), null
        ).orElseThrow();

        assertEquals(1L, initialCounts.observations());
        assertEquals(1L, initialCounts.aggregates());

        var initialHistory = store.latest(Id.ACLED).orElseThrow();
        assertEquals(initialRun, initialHistory.getRunId());
        assertEquals(initialRelease.revision(), initialHistory.getSourceRevision());

        var original = observation();
        assertEquals(10L, original.events());
        assertEquals(5L, original.fatalities());
        assertEquals(new Totals(10, 5), monthlyAggregate());

        UUID revisedRun = UUID.randomUUID();
        Release revisedRelease = release("2026-11-11T06:37:37Z");
        var revisedCounts = store.commit(
                Id.ACLED, revisedRun, Instant.now(), revisedRelease,
                null, observations(99, 42), initialHistory.getId()
        ).orElseThrow();

        assertEquals(1L, revisedCounts.observations());
        assertEquals(1L, revisedCounts.aggregates());

        assertEquals(new Observation(original.id(), 99, 42), observation());
        assertEquals(new Totals(99, 42), monthlyAggregate());
        assertEquals(1L, jdbc.queryForObject(
                "select count(*) from conflict_observation", Long.class));
        assertEquals(1L, jdbc.queryForObject(
                "select count(*) from regional_monthly_conflict", Long.class));

        List<SuccessfulImport> successfulImports = jdbc.query("""
            select run_id, source_revision
            from external_import_history
            where source = ? and success = true
            order by id
            """, (row, index) -> new SuccessfulImport(
                row.getObject("run_id", UUID.class),
                row.getString("source_revision")
        ), Id.ACLED.name());

        assertEquals(List.of(
                new SuccessfulImport(initialRun, initialRelease.revision()),
                new SuccessfulImport(revisedRun, revisedRelease.revision())
        ), successfulImports);

        var latest = store.latest(Id.ACLED).orElseThrow();
        assertEquals(revisedRun, latest.getRunId());
        assertEquals(revisedRelease.resourceId(), latest.getResourceId());
        assertEquals(revisedRelease.revision(), latest.getSourceRevision());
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

    private Observation observation() {
        return jdbc.queryForObject("""
            select conflict_observation_id, events, fatalities
            from conflict_observation
            where admin2_pcode = ? and observation_month = ?
            """, (row, index) -> new Observation(
                row.getLong("conflict_observation_id"),
                row.getLong("events"),
                row.getLong("fatalities")
        ), DISTRICT_PCODE, MONTH);
    }

    private Totals monthlyAggregate() {
        return jdbc.queryForObject("""
            select a.total_events, a.total_fatalities
            from regional_monthly_conflict a
            join region r on r.region_id = a.region_id
            where r.region_name = ? and a.observation_month = ?
            """, (row, index) -> new Totals(
                row.getLong("total_events"),
                row.getLong("total_fatalities")
        ), MonitoringRegionPcode.YANGON.getRegionName(), MONTH);
    }

    private static Release release(String revision) {
        return new Release(
                "acled-test-dataset", "acled-test-resource", "acled-test.xlsx",
                null, revision, null);
    }

    private static List<Object[]> observations(long events, long fatalities) {
        var yangon = MonitoringRegionPcode.YANGON;
        return List.<Object[]>of(new Object[]{
                null, yangon.getPcode(), yangon.getRegionName(),
                DISTRICT_PCODE, "Yangon district", MONTH, events, fatalities
        });
    }

    private record Observation(long id, long events, long fatalities) {}

    private record Totals(long events, long fatalities) {}

    private record SuccessfulImport(UUID runId, String revision) {}

}

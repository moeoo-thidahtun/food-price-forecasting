package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.common.ExternalSqlColumn;
import com.thida.foodpriceforecasting.common.ExternalSqlTable;
import com.thida.foodpriceforecasting.common.MonitoringRegionPcode;
import com.thida.foodpriceforecasting.dto.StoredRawFile;
import com.thida.foodpriceforecasting.entity.ExternalImportHistory;
import com.thida.foodpriceforecasting.external.ExternalSource.Id;
import com.thida.foodpriceforecasting.external.ExternalSource.Release;
import com.thida.foodpriceforecasting.repository.ExternalImportHistoryRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.thida.foodpriceforecasting.common.ExternalSqlColumn.*;
import static com.thida.foodpriceforecasting.common.ExternalSqlTable.*;

@Service
public class ExternalImportStore {
    private static final Map<String, String> PCODES = Arrays.stream(MonitoringRegionPcode.values())
            .collect(Collectors.toUnmodifiableMap(
                    MonitoringRegionPcode::getPcode,
                    MonitoringRegionPcode::getRegionName));

    record Counts(long observations, long aggregates) {}

    private record Table(
            ExternalSqlTable raw,
            List<ExternalSqlColumn> columns,
            List<ExternalSqlColumn> keys,
            ExternalSqlColumn date,
            ExternalSqlTable aggregate,
            List<ExternalSqlColumn> measures,
            String calculation
    ) {}

    private static final Table CONFLICT = new Table(
            CONFLICT_OBSERVATION,
            List.of(REGION_ID, ADMIN1_PCODE, ADMIN1_NAME, ADMIN2_PCODE, ADMIN2_NAME,
                    OBSERVATION_MONTH, EVENTS, FATALITIES),
            List.of(ADMIN2_PCODE, OBSERVATION_MONTH), OBSERVATION_MONTH,
            REGIONAL_MONTHLY_CONFLICT, List.of(TOTAL_EVENTS, TOTAL_FATALITIES),
            "sum(%s), sum(%s)".formatted(qualified("o", EVENTS), qualified("o", FATALITIES)));

    private static final Table RAIN = new Table(
            RAINFALL_OBSERVATION,
            List.of(REGION_ID, OBSERVATION_DATE, RAINFALL_MM, VERSION),
            List.of(REGION_ID, OBSERVATION_DATE), OBSERVATION_DATE,
            REGIONAL_MONTHLY_RAINFALL, List.of(TOTAL_RAINFALL_MM),
            "sum(%s)".formatted(qualified("o", RAINFALL_MM)));

    private static final Table FX = new Table(
            EXCHANGE_RATE_OBSERVATION,
            List.of(REGION_ID, GEO_ID, ADM1_NAME, ADM2_NAME, MARKET_NAME,
                    OBSERVATION_DATE, EXCHANGE_RATE_UNOFFICIAL),
            List.of(GEO_ID, OBSERVATION_DATE), OBSERVATION_DATE,
            REGIONAL_MONTHLY_EXCHANGE_RATE, List.of(AVERAGE_EXCHANGE_RATE),
            "avg(%s)".formatted(qualified("o", EXCHANGE_RATE_UNOFFICIAL)));

    private final JdbcTemplate jdbc;
    private final ExternalImportHistoryRepository history;

    ExternalImportStore(JdbcTemplate jdbc, ExternalImportHistoryRepository history) {
        this.jdbc = jdbc;
        this.history = history;
    }

    Optional<ExternalImportHistory> latest(Id source) {
        return history.findFirstBySourceAndSuccessTrueOrderByIdDesc(source);
    }

    @Transactional
    public Optional<Counts> commit(
            Id source, UUID run, Instant attemptedAt, Release release,
            StoredRawFile file, List<Object[]> rows, Long expectedPreviousId
    ) {
        jdbc.execute("select pg_advisory_xact_lock(" + source.databaseLock + ")");

        Optional<ExternalImportHistory> previous = latest(source);
        if (!Objects.equals(previous.map(ExternalImportHistory::getId).orElse(null),
                expectedPreviousId)) {
            return Optional.empty();
        }

        Table table = switch (source) {
            case ACLED -> CONFLICT;
            case CHIRPS -> RAIN;
            case RTFX -> FX;
        };

        if (rows != null) {
            apply(source, table, rows);
        }

        Counts counts = new Counts(count(table.raw()), count(table.aggregate()));
        ExternalImportHistory entry = entry(source, run, attemptedAt, release, file);
        entry.setSuccess(true);
        entry.setObservationCount(counts.observations());
        entry.setAggregateCount(counts.aggregates());
        history.save(entry);
        return Optional.of(counts);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failure(
            Id source, UUID run, Instant attemptedAt, Release release,
            StoredRawFile file, Exception failure
    ) {
        ExternalImportHistory entry = entry(source, run, attemptedAt, release, file);
        String message = failure.getClass().getSimpleName() + ": "
                + Objects.toString(failure.getMessage(), "");
        entry.setErrorMessage(message.substring(0, Math.min(message.length(), 2000)));
        history.save(entry);
    }

    private void apply(Id source, Table table, List<Object[]> rows) {
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Source contains no eligible observations");
        }
        Map<String, Long> regions = monitoringRegions();

        String stage = STAGE.getTableName();
        String columns = columnNames(table.columns());
        jdbc.execute("""
            create temporary table %s on commit drop as
            select %s from %s with no data
            """.formatted(stage, columns, table.raw().getTableName()));

        String stagingColumns = columns;
        int parameterCount = table.columns().size();
        if (source == Id.CHIRPS) {
            jdbc.execute("alter table %s add column %s varchar(255)"
                    .formatted(stage, SOURCE_CODE.getColumnName()));
            stagingColumns += ", " + SOURCE_CODE.getColumnName();
            parameterCount++;
        }

        jdbc.batchUpdate("insert into %s (%s) values (%s)".formatted(
                        stage, stagingColumns, String.join(", ", Collections.nCopies(parameterCount, "?"))),
                rows);

        if (source == Id.RTFX) {
            jdbc.batchUpdate("update %s set %s = ? where %s = ?".formatted(
                            stage, REGION_ID.getColumnName(), ADM1_NAME.getColumnName()),
                    regions.entrySet().stream()
                            .map(region -> new Object[]{region.getValue(), region.getKey()})
                            .toList());
        } else {
            seedMappings(source, regions);
            ExternalSqlColumn code = source == Id.ACLED ? ADMIN1_PCODE : SOURCE_CODE;
            jdbc.update("""
                update %s s set %s = %s
                from %s m
                where %s = ? and %s = %s
                """.formatted(stage, REGION_ID.getColumnName(), qualified("m", REGION_ID),
                    REGION_SOURCE_MAPPING.getTableName(), qualified("m", SOURCE),
                    qualified("m", SOURCE_REGION_CODE), qualified("s", code)), source.name());
        }

        if (source == Id.CHIRPS) {
            jdbc.update("delete from %s where %s is null"
                    .formatted(stage, REGION_ID.getColumnName()));
            String validRainfall = RAINFALL_MM.getColumnName() + " is not null";
            if (jdbc.queryForObject("select count(*) from %s where %s"
                    .formatted(stage, validRainfall), Long.class) == 0) {
                throw new IllegalArgumentException(
                        "No valid CHIRPS observations matched monitoring regions");
            }
            upsert(table, validRainfall);
            replaceRainfallTotals();
            return;
        }

        String keys = table.keys().stream()
                .map(key -> qualified("o", key) + " = " + qualified("s", key))
                .collect(Collectors.joining(" and "));
        String raw = table.raw().getTableName();
        String affected = AFFECTED.getTableName();
        String aggregate = table.aggregate().getTableName();

        jdbc.update("""
            delete from %s s using %s o
            where %s and row(%s) is not distinct from row(%s)
            """.formatted(stage, raw, keys,
                qualifiedColumns("o", table.columns()), qualifiedColumns("s", table.columns())));

        jdbc.execute("""
            create temporary table %s on commit drop as
            select %s, %s as %s
            from %s s where %s is not null
            union
            select %s, %s
            from %s o join %s s on %s
            where %s is not null
            """.formatted(affected, qualified("s", REGION_ID), month(table, "s"),
                OBSERVATION_MONTH.getColumnName(), stage, qualified("s", REGION_ID),
                qualified("o", REGION_ID), month(table, "o"), raw, stage, keys,
                qualified("o", REGION_ID)));

        upsert(table, "true");

        jdbc.update("""
            delete from %s a using %s x
            where %s = %s and %s = %s
            """.formatted(aggregate, affected, qualified("a", REGION_ID),
                qualified("x", REGION_ID), qualified("a", OBSERVATION_MONTH),
                qualified("x", OBSERVATION_MONTH)));

        jdbc.update("""
            insert into %s (%s, %s, %s)
            select %s, %s, %s
            from %s x join %s o on %s = %s and %s = %s
            group by %s, %s
            """.formatted(aggregate, REGION_ID.getColumnName(),
                OBSERVATION_MONTH.getColumnName(), columnNames(table.measures()),
                qualified("o", REGION_ID), qualified("x", OBSERVATION_MONTH), table.calculation(),
                affected, raw, qualified("o", REGION_ID), qualified("x", REGION_ID),
                month(table, "o"), qualified("x", OBSERVATION_MONTH),
                qualified("o", REGION_ID), qualified("x", OBSERVATION_MONTH)));
    }

    private void upsert(Table table, String predicate) {
        String columns = columnNames(table.columns());
        String keys = columnNames(table.keys());
        List<ExternalSqlColumn> values = table.columns().stream()
                .filter(column -> !table.keys().contains(column))
                .toList();
        String updates = values.stream()
                .map(column -> column.getColumnName() + " = " + qualified("excluded", column))
                .collect(Collectors.joining(", "));

        jdbc.update("""
            insert into %s as existing (%s)
            select %s from %s where %s
            on conflict (%s) do update set %s
            where row(%s) is distinct from row(%s)
            """.formatted(table.raw().getTableName(), columns, columns, STAGE.getTableName(),
                predicate, keys, updates, qualifiedColumns("existing", values),
                qualifiedColumns("excluded", values)));
    }

    private void replaceRainfallTotals() {
        String complete = COMPLETE_RAIN.getTableName();
        String aggregate = RAIN.aggregate().getTableName();
        String regionId = REGION_ID.getColumnName();
        String observationMonth = OBSERVATION_MONTH.getColumnName();
        String observationDate = OBSERVATION_DATE.getColumnName();
        String rainfall = RAINFALL_MM.getColumnName();
        String total = TOTAL_RAINFALL_MM.getColumnName();
        String month = calendarMonth(observationDate);
        String columns = columnNames(List.of(REGION_ID, OBSERVATION_MONTH, TOTAL_RAINFALL_MM));
        String key = columnNames(List.of(REGION_ID, OBSERVATION_MONTH));

        jdbc.execute("""
            create temporary table %s on commit drop as
            select %s, %s as %s, sum(%s) as %s
            from %s
            group by %s, %s
            having count(*) = 3 and count(%s) = 3
               and count(distinct extract(day from %s)) = 3
            """.formatted(complete, regionId, month, observationMonth, rainfall, total,
                STAGE.getTableName(), regionId, month, rainfall, observationDate));

        jdbc.update("""
            delete from %s a
            where not exists (
                select 1 from %s c
                where %s = %s and %s = %s
            )
            """.formatted(aggregate, complete, qualified("c", REGION_ID), qualified("a", REGION_ID),
                qualified("c", OBSERVATION_MONTH), qualified("a", OBSERVATION_MONTH)));

        jdbc.update("""
            insert into %s as existing (%s)
            select %s from %s where true
            on conflict (%s) do update
            set %s = %s
            where %s is distinct from %s
            """.formatted(aggregate, columns, columns, complete, key, total,
                qualified("excluded", TOTAL_RAINFALL_MM), qualified("existing", TOTAL_RAINFALL_MM),
                qualified("excluded", TOTAL_RAINFALL_MM)));
    }

    private Map<String, Long> monitoringRegions() {
        Map<String, Long> regions = new HashMap<>();
        String regionName = REGION_NAME.getColumnName();
        String regionId = REGION_ID.getColumnName();

        jdbc.query("select %s, %s from %s".formatted(regionName, regionId, REGION.getTableName()),
                row -> {
                    String name = row.getString(regionName);
                    if (PCODES.containsValue(name)) {
                        regions.put(name, row.getLong(regionId));
                    }
                });

        if (regions.size() != PCODES.size()) {
            throw new IllegalStateException(
                    "The existing region table does not contain all 15 approved monitoring regions");
        }
        return regions;
    }

    private void seedMappings(Id source, Map<String, Long> regions) {
        String mapping = REGION_SOURCE_MAPPING.getTableName();
        String sourceColumn = SOURCE.getColumnName();
        String sourceCode = SOURCE_REGION_CODE.getColumnName();
        String regionId = REGION_ID.getColumnName();

        jdbc.batchUpdate("""
            insert into %s (%s, %s, %s)
            values (?, ?, ?)
            on conflict (%s, %s) do nothing
            """.formatted(mapping, sourceColumn, sourceCode, regionId, sourceColumn, sourceCode),
                PCODES.entrySet().stream()
                        .map(code -> new Object[]{source.name(), code.getKey(), regions.get(code.getValue())})
                        .toList());

        jdbc.query("select %s, %s from %s where %s = ?"
                .formatted(sourceCode, regionId, mapping, sourceColumn), row -> {
            String code = row.getString(sourceCode);
            Long expected = PCODES.containsKey(code) ? regions.get(PCODES.get(code)) : null;
            if (!Objects.equals(expected, row.getLong(regionId))) {
                throw new IllegalStateException("Unapproved mapping for " + source + " " + code);
            }
        }, source.name());
    }

    private long count(ExternalSqlTable table) {
        return jdbc.queryForObject("select count(*) from " + table.getTableName(), Long.class);
    }

    private static String month(Table table, String alias) {
        String date = qualified(alias, table.date());
        return table == CONFLICT ? date : calendarMonth(date);
    }

    private static String calendarMonth(String date) {
        return "date_trunc('month', " + date + "::timestamp)::date";
    }

    private static String columnNames(List<ExternalSqlColumn> columns) {
        return columns.stream()
                .map(ExternalSqlColumn::getColumnName)
                .collect(Collectors.joining(", "));
    }

    private static String qualified(String alias, ExternalSqlColumn column) {
        return alias + "." + column.getColumnName();
    }

    private static String qualifiedColumns(String alias, List<ExternalSqlColumn> columns) {
        return columns.stream()
                .map(column -> qualified(alias, column))
                .collect(Collectors.joining(", "));
    }

    private static ExternalImportHistory entry(
            Id source, UUID run, Instant attemptedAt, Release release, StoredRawFile file
    ) {
        var entry = new ExternalImportHistory();
        entry.setSource(source);
        entry.setRunId(run);
        entry.setAttemptedAt(attemptedAt);

        if (release != null) {
            entry.setDatasetId(release.datasetId());
            entry.setResourceId(release.resourceId());
            entry.setReleaseDate(release.date());
            entry.setSourceRevision(release.revision());
            entry.setFilename(release.filename());
        }
        if (file != null) {
            entry.setArchiveLocation(file.storageLocation());
            entry.setSha256(file.sha256Checksum());
        }
        return entry;
    }
}
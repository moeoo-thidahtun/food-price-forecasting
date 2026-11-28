package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.ExternalSqlColumn;
import com.thida.foodpriceforecasting.common.ExternalSqlTable;
import com.thida.foodpriceforecasting.dto.ExternalFactorPreparationDiagnostics;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyConflictRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyExchangeRateRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyRainfallRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.MathContext;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(
        ForecastPreparationRealDataSmokeTest.ReadOnlyConfiguration.class
)
@EnabledIfSystemProperty(named = "forecast.realData", matches = "true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastPreparationRealDataSmokeTest {
    private static final String DATABASE = "food_price_forecasting_test";
    private static final String USERNAME = "reader";
    private static final String PASSWORD_VARIABLE = "FORECAST_READER_PASSWORD";

    private static final String JDBC_URL =
            "jdbc:postgresql://localhost:5432/" + DATABASE
                    + "?currentSchema=public"
                    + "&options=-c%20default_transaction_read_only%3Don"
                    + "&readOnlyMode=transaction"
                    + "&ApplicationName=forecast_preparation_readonly_smoke";

    private static final LocalDate JANUARY_2025 = LocalDate.of(2025, 1, 1);

    @Autowired
    private ForecastPreparationService service;

    @Autowired
    private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    /*
     * The test and service share one real, read-only PostgreSQL snapshot.
     * There is no Spring Boot application startup in this context.
     */
    @Test
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    void preparesAndPrintsActualHistoricalData() throws Exception {
        assertConnectionSafeguards();
        assertTrue(AopUtils.isAopProxy(service));

        verifyAndPrint("Kachin", true);
        verifyAndPrint("Yangon", false);
    }

    private void verifyAndPrint(String regionName, boolean expectFullWindow)
            throws Exception {
        Long regionId = jdbc.queryForObject("""
            select region_id
            from public.region
            where region_name = ?
            """, Long.class, regionName);

        Long foodId = jdbc.queryForObject("""
            select food_id
            from public.food
            where food_name = ?
            """, Long.class, "Rice (low quality)");

        Bounds bounds = jdbc.queryForObject("""
            select min(observation_month) as first_month,
                   max(observation_month) as latest_month
            from public.regional_food_price
            where region_id = ? and food_id = ? and unit = ?
            """, (row, index) -> new Bounds(
                row.getObject("first_month", LocalDate.class),
                row.getObject("latest_month", LocalDate.class)
        ), regionId, foodId, "KG");

        assertNotNull(bounds);
        assertNotNull(bounds.firstMonth());
        assertNotNull(bounds.latestMonth());

        LocalDate expectedStart = bounds.latestMonth().minusMonths(119);
        if (bounds.firstMonth().isAfter(expectedStart)) {
            expectedStart = bounds.firstMonth();
        }

        ForecastPreparationRequest request = service.prepare(
                new ForecastPreparationSelection(regionId, foodId, "KG"));

        Map<LocalDate, BigDecimal> targets = readTargets(
                regionId, foodId, expectedStart, bounds.latestMonth());

        Factor rainfall = readFactor(
                ExternalSqlTable.REGIONAL_MONTHLY_RAINFALL,
                ExternalSqlColumn.TOTAL_RAINFALL_MM,
                regionId, expectedStart, bounds.latestMonth());

        Factor conflict = readFactor(
                ExternalSqlTable.REGIONAL_MONTHLY_CONFLICT,
                ExternalSqlColumn.TOTAL_EVENTS,
                regionId, expectedStart, bounds.latestMonth());

        Factor exchange = readFactor(
                ExternalSqlTable.REGIONAL_MONTHLY_EXCHANGE_RATE,
                ExternalSqlColumn.AVERAGE_EXCHANGE_RATE,
                regionId, expectedStart, bounds.latestMonth());

        int calendarCount = Math.toIntExact(
                ChronoUnit.MONTHS.between(expectedStart, bounds.latestMonth()) + 1);

        assertTrue(targets.size() >= 36, "Selected series needs 36 actual observations");
        assertTrue(calendarCount <= 120);
        if (expectFullWindow) {
            assertEquals(120, calendarCount, "Kachin rice should exercise the full window");
        }

        assertEquals(regionId, request.regionId());
        assertEquals(foodId, request.foodId());
        assertEquals("KG", request.unit());
        assertEquals("MMK", request.currency());
        assertEquals("1.0", request.contractVersion());
        assertNotNull(request.requestId());
        assertEquals(bounds.latestMonth(), request.forecastOrigin());
        assertEquals(3, request.horizon());
        assertEquals(List.of(
                bounds.latestMonth().plusMonths(1),
                bounds.latestMonth().plusMonths(2),
                bounds.latestMonth().plusMonths(3)
        ), request.forecastMonths());

        assertEquals(calendarCount, request.history().size());

        int currentGap = 0;
        int longestGap = 0;

        for (int index = 0; index < calendarCount; index++) {
            LocalDate month = expectedStart.plusMonths(index);
            var prepared = request.history().get(index);

            assertEquals(month, prepared.month());

            BigDecimal observedTarget = targets.get(month);
            if (observedTarget == null) {
                assertNull(prepared.foodPrice(), "Missing target must remain null for " + month);
                currentGap++;
                longestGap = Math.max(longestGap, currentGap);
            } else {
                assertDecimal(observedTarget, prepared.foodPrice());
                currentGap = 0;
            }

            assertDecimal(rainfall.valueAt(month), prepared.rainfallMm());
            assertDecimal(conflict.valueAt(month), prepared.conflictEvents());
            assertDecimal(exchange.valueAt(month), prepared.exchangeRate());
        }

        var diagnostics = request.diagnostics();
        assertEquals(expectedStart, diagnostics.trainingStartMonth());
        assertEquals(bounds.latestMonth(), diagnostics.trainingEndMonth());
        assertEquals(calendarCount, diagnostics.calendarMonthCount());
        assertEquals(targets.size(), diagnostics.observedFoodPriceCount());
        assertEquals(calendarCount - targets.size(), diagnostics.missingFoodPriceCount());
        assertEquals(longestGap, diagnostics.longestConsecutiveMissingGap());
        assertEquals(bounds.latestMonth(), diagnostics.latestObservedFoodPriceMonth());

        YearMonth preparationMonth = YearMonth.from(
                request.preparedAt().atZone(ZoneId.of("America/Los_Angeles")));

        int expectedAge = Math.toIntExact(ChronoUnit.MONTHS.between(
                YearMonth.from(bounds.latestMonth()), preparationMonth));

        assertEquals(expectedAge, diagnostics.dataAgeMonths());

        verifyFactorDiagnostics(rainfall, diagnostics.rainfall(), calendarCount);
        verifyFactorDiagnostics(conflict, diagnostics.conflict(), calendarCount);
        verifyFactorDiagnostics(exchange, diagnostics.exchangeRate(), calendarCount);

        verifyJanuary2025(request, targets, expectedStart, bounds.latestMonth());

        System.out.println();
        System.out.println("REAL-DATA PREPARATION VERIFIED");
        System.out.println(
                "Region=" + regionName
                        + ", food=Rice (low quality)"
                        + ", training=" + expectedStart + " to " + bounds.latestMonth()
                        + ", observed=" + targets.size()
                        + ", missing=" + diagnostics.missingFoodPriceCount()
                        + ", longestGap=" + longestGap
                        + ", dataAgeMonths=" + expectedAge
        );
        System.out.println(json.writerWithDefaultPrettyPrinter().writeValueAsString(request));
    }

    private void verifyJanuary2025(
            ForecastPreparationRequest request,
            Map<LocalDate, BigDecimal> targets,
            LocalDate start,
            LocalDate end
    ) throws Exception {
        if (JANUARY_2025.isBefore(start) || JANUARY_2025.isAfter(end)) {
            return;
        }

        /*
         * January 2025 was absent in the reviewed real dataset.
         * A later source backfill will intentionally flag this assertion for review.
         */
        assertFalse(
                targets.containsKey(JANUARY_2025),
                "January 2025 now has an observation; review the source backfill"
        );

        int index = Math.toIntExact(
                ChronoUnit.MONTHS.between(start, JANUARY_2025));

        assertEquals(JANUARY_2025, request.history().get(index).month());
        assertNull(request.history().get(index).foodPrice());

        var tree = json.readTree(json.writeValueAsString(request));
        var january = tree.get("history").get(index);

        assertEquals("2025-01-01", january.get("month").asText());
        assertTrue(january.has("foodPrice"));
        assertTrue(january.get("foodPrice").isNull());
    }

    private Map<LocalDate, BigDecimal> readTargets(
            Long regionId,
            Long foodId,
            LocalDate start,
            LocalDate end
    ) {
        Map<LocalDate, BigDecimal> values = new HashMap<>();

        jdbc.query("""
            select observation_month, representative_price
            from public.regional_food_price
            where region_id = ? and food_id = ? and unit = ?
              and observation_month between ? and ?
            order by observation_month
            """, row -> {
            LocalDate month = row.getObject("observation_month", LocalDate.class);
            BigDecimal price = row.getBigDecimal("representative_price");
            assertNotNull(price);
            assertNull(values.put(month, price), "Duplicate target month: " + month);
        }, regionId, foodId, "KG", start, end);

        return values;
    }

    private Factor readFactor(
            ExternalSqlTable table,
            ExternalSqlColumn column,
            Long regionId,
            LocalDate start,
            LocalDate end
    ) {
        Map<LocalDate, BigDecimal> values = new HashMap<>();
        String valueColumn = column.getColumnName();

        // Identifiers come only from the project's fixed SQL enums.
        String sql = """
            select observation_month, %s
            from public.%s
            where region_id = ?
              and observation_month between ? and ?
            order by observation_month
            """.formatted(valueColumn, table.getTableName());

        jdbc.query(sql, row -> {
            LocalDate month = row.getObject("observation_month", LocalDate.class);
            BigDecimal value = row.getBigDecimal(valueColumn);
            assertNotNull(value);
            assertNull(values.put(month, value), "Duplicate external month: " + month);
        }, regionId, start, end);

        assertFalse(values.isEmpty(), "No observations in " + table.getTableName());

        BigDecimal sum = values.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mean = sum.divide(
                BigDecimal.valueOf(values.size()), MathContext.DECIMAL128);

        return new Factor(values, mean);
    }

    private static void verifyFactorDiagnostics(
            Factor expected,
            ExternalFactorPreparationDiagnostics actual,
            int calendarCount
    ) {
        assertEquals(expected.observed().size(), actual.observedCount());
        assertEquals(
                calendarCount - expected.observed().size(),
                actual.imputedCount()
        );
        assertDecimal(expected.mean(), actual.observedMean());
    }

    private void assertConnectionSafeguards() {
        assertEquals(DATABASE,
                jdbc.queryForObject("select current_database()", String.class));
        assertEquals(USERNAME,
                jdbc.queryForObject("select current_user", String.class));
        assertEquals("on",
                jdbc.queryForObject("show transaction_read_only", String.class));
        assertEquals("on",
                jdbc.queryForObject("show default_transaction_read_only", String.class));
        assertEquals("repeatable read",
                jdbc.queryForObject("show transaction_isolation", String.class));
    }

    private static void assertDecimal(BigDecimal expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, expected.compareTo(actual));
    }

    private record Bounds(LocalDate firstMonth, LocalDate latestMonth) {
    }

    private record Factor(
            Map<LocalDate, BigDecimal> observed,
            BigDecimal mean
    ) {
        BigDecimal valueAt(LocalDate month) {
            return observed.getOrDefault(month, mean);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(
            basePackageClasses = RegionalFoodPriceRepository.class
    )
    static class ReadOnlyConfiguration {
        @Bean(destroyMethod = "close")
        HikariDataSource dataSource() throws Exception {
            String password = System.getenv(PASSWORD_VARIABLE);
            if (password == null || password.isEmpty()) {
                throw new IllegalStateException(
                        PASSWORD_VARIABLE + " must contain the reader account password");
            }

            var configuration = new HikariConfig();
            configuration.setJdbcUrl(JDBC_URL);
            configuration.setUsername(USERNAME);
            configuration.setPassword(password);
            configuration.setDriverClassName("org.postgresql.Driver");
            configuration.setReadOnly(true);
            configuration.setMaximumPoolSize(2);
            configuration.setMinimumIdle(0);
            configuration.setConnectionTimeout(10_000);
            configuration.setPoolName("forecast-reader-smoke");

            var dataSource = new HikariDataSource(configuration);

            // Verify the physical connection before Hibernate initializes.
            try (Connection connection = dataSource.getConnection();
                 var statement = connection.createStatement();
                 var result = statement.executeQuery("""
                     select current_database(), current_user,
                            current_setting('transaction_read_only'),
                            current_setting('default_transaction_read_only')
                     """)) {
                if (!result.next()
                        || !DATABASE.equals(result.getString(1))
                        || !USERNAME.equals(result.getString(2))
                        || !"on".equals(result.getString(3))
                        || !"on".equals(result.getString(4))
                        || !connection.isReadOnly()) {
                    throw new IllegalStateException(
                            "Database connection failed the reader safeguards");
                }
            } catch (Exception failure) {
                dataSource.close();
                throw failure;
            }

            return dataSource;
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(
                DataSource dataSource
        ) {
            var adapter = new HibernateJpaVendorAdapter();
            adapter.setGenerateDdl(false);

            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setJpaVendorAdapter(adapter);
            factory.setPackagesToScan("com.thida.foodpriceforecasting.entity");
            factory.setPersistenceUnitName("forecast-readonly-smoke");

            factory.setJpaPropertyMap(Map.of(
                    "hibernate.hbm2ddl.auto", "none",
                    "jakarta.persistence.schema-generation.database.action", "none",
                    "jakarta.persistence.schema-generation.scripts.action", "none",
                    "hibernate.default_schema", "public",
                    "hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl"
            ));

            return factory;
        }

        @Bean
        JpaTransactionManager transactionManager(
                EntityManagerFactory entityManagerFactory
        ) {
            return new JpaTransactionManager(entityManagerFactory);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean("forecastPreparationClock")
        Clock forecastPreparationClock() {
            return Clock.fixed(
                    Instant.now(),
                    ZoneId.of("America/Los_Angeles")
            );
        }

        @Bean
        ForecastPreparationService forecastPreparationService(
                RegionRepository regions,
                FoodRepository foods,
                RegionalFoodPriceRepository foodPrices,
                RegionalMonthlyRainfallRepository rainfall,
                RegionalMonthlyConflictRepository conflict,
                RegionalMonthlyExchangeRateRepository exchangeRates,
                Clock forecastPreparationClock
        ) {
            return new ForecastPreparationService(
                    regions,
                    foods,
                    foodPrices,
                    rainfall,
                    conflict,
                    exchangeRates,
                    forecastPreparationClock
            );
        }
    }
}


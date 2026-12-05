package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.client.ForecastClient;
import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.config.ForecastPreparationConfiguration;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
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

import java.time.Duration;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(
        ForecastRealRequestDiagnosticTest.DiagnosticConfiguration.class
)
@TestPropertySource(
        locations = "file:src/main/resources/application.properties",
        properties = {
                "spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5432/food_price_forecasting}",
                "spring.datasource.username=${DB_USERNAME:postgres}",
                "spring.datasource.password=${DB_PASSWORD}",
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

                "spring.datasource.hikari.read-only=true",
                "spring.datasource.hikari.connection-init-sql=SET default_transaction_read_only = on",

                "forecast.response-timeout=180s",
                "forecast.scheduler-enabled=false",
                "monitoring.import.enabled=false",
                "wfp.enabled=false",
                "external.acled.enabled=false",
                "external.chirps.enabled=false",
                "external.rtfx.enabled=false"
        }
)
@EnabledIfSystemProperty(
        named = "forecast.diagnostic.realRequest",
        matches = "true"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ForecastRealRequestDiagnosticTest {

    private static final String DATABASE =
            "food_price_forecasting";

    @Autowired
    private ForecastPreparationService preparation;

    @Autowired
    private ForecastClient client;

    @Autowired
    private ForecastProperties properties;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void diagnoseRealForecastRequestWithoutPersistence() {
        assertEquals(
                DATABASE,
                jdbc.queryForObject(
                        "select current_database()", String.class),
                "This diagnostic must use the main database");

        assertEquals(
                "on",
                jdbc.queryForObject(
                        "show default_transaction_read_only",
                        String.class));

        assertEquals(
                "on",
                jdbc.queryForObject(
                        "show transaction_read_only",
                        String.class));

        assertEquals(
                Duration.ofSeconds(180),
                properties.getResponseTimeout());

        System.out.println();
        System.out.println("=== Real forecasting request diagnostic ===");
        System.out.println("Database: " + DATABASE);
        System.out.println("Selection: region=1, food=62, unit=L");
        System.out.println("FastAPI: " + properties.getBaseUrl());
        System.out.println(
                "Response timeout: " + properties.getResponseTimeout());

        long totalStarted = System.nanoTime();

        try {
            ForecastPreparationRequest request;
            long preparationStarted = System.nanoTime();

            try {
                request = preparation.prepare(
                        new ForecastPreparationSelection(
                                1L, 62L, "L"));
            } finally {
                printDuration(
                        "Preparation time",
                        System.nanoTime() - preparationStarted);
            }

            var diagnostics = request.diagnostics();

            System.out.println("Request ID: " + request.requestId());
            System.out.println(
                    "Forecast origin: " + request.forecastOrigin());

            System.out.println(
                    "Training period: "
                            + diagnostics.trainingStartMonth()
                            + " through "
                            + diagnostics.trainingEndMonth());

            System.out.println(
                    "Observed food prices: "
                            + diagnostics.observedFoodPriceCount());

            System.out.println(
                    "Total historical months: "
                            + request.history().size());

            System.out.println(
                    "Forecast months: " + request.forecastMonths());

            assertEquals(
                    Constants.FORECAST_HORIZON,
                    request.horizon());

            assertNull(
                    request.reusableExternalForecast(),
                    "This diagnostic must exercise external model fitting");

            assertFalse(
                    TransactionSynchronizationManager
                            .isActualTransactionActive(),
                    "FastAPI must be called outside a database transaction");

            long requestStarted = System.nanoTime();

            try {
                // Exactly one POST, without ForecastService persistence.
                var response = client.generate(request);

                System.out.println(
                        "Returned status: " + response.status());

                System.out.println(
                        "Error message: " + response.errorMessage());

                for (var prediction : response.forecasts()) {
                    System.out.printf(
                            Locale.ROOT,
                            "%s | foodPrice=%s | rainfallMm=%s "
                                    + "| conflictEvents=%s | exchangeRate=%s%n",
                            prediction.month(),
                            prediction.foodPrice().toPlainString(),
                            prediction.rainfallMm().toPlainString(),
                            prediction.conflictEvents().toPlainString(),
                            prediction.exchangeRate().toPlainString());
                }

            } catch (ForecastClientException exception) {
                System.out.println(
                        "FastAPI call failed: " + exception.getMessage());

                System.out.println(
                        "Retryable classification: "
                                + exception.isRetryable());

                Throwable cause = exception.getCause();

                while (cause != null) {
                    System.out.println(
                            "Cause: "
                                    + cause.getClass().getName()
                                    + ": " + cause.getMessage());

                    cause = cause.getCause();
                }

                throw exception;

            } finally {
                printDuration(
                        "FastAPI request duration",
                        System.nanoTime() - requestStarted);
            }

        } finally {
            printDuration(
                    "Total execution time",
                    System.nanoTime() - totalStarted);

            System.out.println("=== Diagnostic finished ===");
            System.out.println();
        }
    }

    private static void printDuration(
            String label,
            long nanoseconds
    ) {
        System.out.printf(
                Locale.ROOT,
                "%s: %.3f seconds%n",
                label,
                nanoseconds / 1_000_000_000.0);
    }

    /*
    Explicitly loaded only by this test.
    No main application component scanning or startup lifecycle.
     */
    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableConfigurationProperties(ForecastProperties.class)
    @EntityScan(basePackageClasses = RegionalFoodPrice.class)
    @EnableJpaRepositories(
            basePackageClasses = RegionalFoodPriceRepository.class)
    @Import({
            ForecastPreparationService.class,
            ForecastPreparationConfiguration.class,
            ForecastClient.class
    })
    static class DiagnosticConfiguration {
    }
}


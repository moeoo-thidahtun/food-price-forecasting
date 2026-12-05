package com.thida.foodpriceforecasting.dto;

import com.thida.foodpriceforecasting.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class ReusableExternalForecastTest {
    private static final BigDecimal EXCHANGE =
            new BigDecimal("2000.98765432109876543210987654321");

    private final JsonMapper json = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private ForecastPreparationRequest request;

    @BeforeEach
    void setUp() throws IOException {
        request = json.readValue(
                Files.readString(Path.of(
                        "forecasting-service",
                        "tests",
                        "fixtures",
                        "step2-prepared-request.json")),
                ForecastPreparationRequest.class);
    }

    @Test
    void existingFixtureAndConstructorRemainCompatible() {
        assertNull(request.reusableExternalForecast());

        ForecastPreparationRequest reconstructed =
                new ForecastPreparationRequest(
                        request.requestId(),
                        request.contractVersion(),
                        request.regionId(),
                        request.foodId(),
                        request.unit(),
                        request.currency(),
                        request.preparedAt(),
                        request.forecastOrigin(),
                        request.horizon(),
                        request.forecastMonths(),
                        request.history(),
                        request.diagnostics());

        assertEquals(request, reconstructed);
        assertEquals(
                Constants.FORECAST_CONTRACT_VERSION,
                reconstructed.contractVersion());

        var document = json.readTree(
                json.writeValueAsString(reconstructed));

        assertFalse(document.has("reusableExternalForecast"));

        for (int index = 0; index < request.history().size(); index++) {
            if (request.history().get(index).foodPrice() == null) {
                assertTrue(
                        document.path("history").get(index)
                                .path("foodPrice").isNull());
            }
        }
    }

    @Test
    void bundleRoundtripPreservesDecimalValuesAndMetadata() {
        ForecastPreparationRequest withBundle =
                request.withReusableExternalForecast(bundle());

        String text = json.writeValueAsString(withBundle);

        ForecastPreparationRequest decoded = json.readValue(
                text,
                ForecastPreparationRequest.class);

        assertEquals(withBundle, decoded);
        assertEquals(
                EXCHANGE,
                decoded.reusableExternalForecast()
                        .forecasts().getFirst().exchangeRate());

        assertEquals(
                bundle().models(),
                decoded.reusableExternalForecast().models());

        assertTrue(text.contains(EXCHANGE.toPlainString()));

        var prediction = json.readTree(text)
                .path("reusableExternalForecast")
                .path("forecasts")
                .get(0);

        assertTrue(prediction.path("exchangeRate").isNumber());
        assertFalse(prediction.has("foodPrice"));
    }

    @Test
    void acceptsZeroRainfallAndFractionalConflict() {
        ExternalFactorPrediction prediction =
                new ExternalFactorPrediction(
                        request.forecastMonths().getFirst(),
                        BigDecimal.ZERO,
                        new BigDecimal("0.25"),
                        EXCHANGE);

        assertEquals(BigDecimal.ZERO, prediction.rainfallMm());
        assertEquals(
                new BigDecimal("0.25"),
                prediction.conflictEvents());
    }

    @Test
    void rejectsInvalidMeasurementsAndMonth() {
        LocalDate month = request.forecastMonths().getFirst();

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorPrediction(
                        month, null, BigDecimal.ZERO, EXCHANGE));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorPrediction(
                        month, BigDecimal.ONE.negate(),
                        BigDecimal.ZERO, EXCHANGE));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorPrediction(
                        month, BigDecimal.ZERO,
                        BigDecimal.ONE.negate(), EXCHANGE));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorPrediction(
                        month, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorPrediction(
                        month.plusDays(1), BigDecimal.ZERO,
                        BigDecimal.ZERO, EXCHANGE));
    }

    @Test
    void rejectsIncompleteOrUnorderedBundle() {
        var rows = new ArrayList<>(bundle().forecasts());

        rows.removeLast();

        assertThrows(IllegalArgumentException.class,
                () -> new ReusableExternalForecast(
                        rows, modelInformation()));

        var reversed = bundle().forecasts().reversed();

        assertThrows(IllegalArgumentException.class,
                () -> new ReusableExternalForecast(
                        reversed, modelInformation()));
    }

    @Test
    void rejectsBundleForDifferentForecastMonths() {
        List<ExternalFactorPrediction> rows =
                request.forecastMonths().stream()
                        .map(month -> new ExternalFactorPrediction(
                                month.plusMonths(1),
                                BigDecimal.ZERO,
                                new BigDecimal("2.5"),
                                EXCHANGE))
                        .toList();

        ReusableExternalForecast differentMonths =
                new ReusableExternalForecast(rows, modelInformation());

        assertThrows(IllegalArgumentException.class,
                () -> request.withReusableExternalForecast(
                        differentMonths));
    }

    @Test
    void rejectsMissingOrBlankMetadata() {
        ForecastModelDetails valid = model();

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorModelInformation(
                        null, valid, valid));

        ForecastModelDetails blankName =
                new ForecastModelDetails(
                        " ", Map.of("order", "(1,0,1)"));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorModelInformation(
                        blankName, valid, valid));

        ForecastModelDetails emptyParameters =
                new ForecastModelDetails("Test model", Map.of());

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorModelInformation(
                        emptyParameters, valid, valid));

        ForecastModelDetails blankParameter =
                new ForecastModelDetails(
                        "Test model", Map.of("order", " "));

        assertThrows(IllegalArgumentException.class,
                () -> new ExternalFactorModelInformation(
                        blankParameter, valid, valid));
    }

    @Test
    void bundleMakesAnImmutableCopyOfForecasts() {
        var rows = new ArrayList<>(bundle().forecasts());

        ReusableExternalForecast copied =
                new ReusableExternalForecast(rows, modelInformation());

        rows.clear();

        assertEquals(
                Constants.FORECAST_HORIZON,
                copied.forecasts().size());

        assertThrows(UnsupportedOperationException.class,
                () -> copied.forecasts().clear());
    }

    private ReusableExternalForecast bundle() {
        List<ExternalFactorPrediction> rows =
                request.forecastMonths().stream()
                        .map(month -> new ExternalFactorPrediction(
                                month,
                                BigDecimal.ZERO,
                                new BigDecimal("2.5"),
                                EXCHANGE))
                        .toList();

        return new ReusableExternalForecast(rows, modelInformation());
    }

    private ExternalFactorModelInformation modelInformation() {
        return new ExternalFactorModelInformation(
                model(), model(), model());
    }

    private ForecastModelDetails model() {
        // Synthetic metadata used only for contract tests.
        return new ForecastModelDetails(
                "Contract test model",
                Map.of(
                        "order", "(1,0,1)",
                        "warnings", "Original model warning"));
    }
}

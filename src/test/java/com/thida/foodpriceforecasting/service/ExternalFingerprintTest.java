package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.dto.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.thida.foodpriceforecasting.service.ForecastServiceTest.request;
import static org.junit.jupiter.api.Assertions.*;

class ExternalFingerprintTest {

    private ForecastPreparationRequest original() {
        return request(
                6L,
                new BigDecimal("1000"),
                Instant.parse("2026-12-02T00:00:00Z"));
    }

    @Test
    void foodPriceFoodAndUnitDoNotChangeExternalFingerprint() {
        var first = original();

        var second = copy(
                request(6L, new BigDecimal("9999"), first.preparedAt()),
                146L,
                "OTHER UNIT",
                first.history());

        assertEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(second, "revision-1"));

        assertNotEquals(
                ForecastService.fingerprint(first, "revision-1"),
                ForecastService.fingerprint(second, "revision-1"));
    }

    @Test
    void changedExternalInputChangesFingerprint() {
        var first = original();
        var history = new ArrayList<>(first.history());
        var row = history.getFirst();

        history.set(0, new ForecastHistoryMonth(
                row.month(),
                row.foodPrice(),
                row.rainfallMm().add(BigDecimal.ONE),
                row.conflictEvents(),
                row.exchangeRate()));

        var second = copy(
                first, first.foodId(), first.unit(), history);

        assertNotEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(second, "revision-1"));
    }

    @Test
    void regionRevisionAndHistoryWindowAffectCompatibility() {
        var first = original();

        var otherRegion = request(
                7L,
                new BigDecimal("1000"),
                first.preparedAt());

        assertNotEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(otherRegion, "revision-1"));

        assertNotEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(first, "revision-2"));

        var shorter = copy(
                first,
                first.foodId(),
                first.unit(),
                first.history().subList(1, first.history().size()));

        assertNotEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(shorter, "revision-1"));

        assertEquals(
                Constants.FORECAST_FINGERPRINT_LENGTH,
                ForecastService.externalFingerprint(
                        first, "revision-1").length());
    }

    @Test
    void numericScaleDoesNotChangeCompatibility() {
        var first = original();

        List<ForecastHistoryMonth> scaled = first.history().stream()
                .map(row -> new ForecastHistoryMonth(
                        row.month(),
                        row.foodPrice(),
                        row.rainfallMm().setScale(
                                row.rainfallMm().scale() + 2),
                        row.conflictEvents().setScale(
                                row.conflictEvents().scale() + 2),
                        row.exchangeRate().setScale(
                                row.exchangeRate().scale() + 2)))
                .toList();

        var second = copy(
                first, first.foodId(), first.unit(), scaled);

        assertEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(second, "revision-1"));
    }

    @Test
    void optionalBundleDoesNotChangeEitherFingerprint() {
        var first = original();
        var model = new ForecastModelDetails(
                "Contract test model",
                Map.of("order", "(1,0,1)"));

        var bundle = new ReusableExternalForecast(
                first.forecastMonths().stream()
                        .map(month -> new ExternalFactorPrediction(
                                month,
                                BigDecimal.ZERO,
                                new BigDecimal("2.5"),
                                new BigDecimal("2000")))
                        .toList(),
                new ExternalFactorModelInformation(
                        model, model, model));

        var second = first.withReusableExternalForecast(bundle);

        assertEquals(
                ForecastService.fingerprint(first, "revision-1"),
                ForecastService.fingerprint(second, "revision-1"));

        assertEquals(
                ForecastService.externalFingerprint(first, "revision-1"),
                ForecastService.externalFingerprint(second, "revision-1"));
    }

    private ForecastPreparationRequest copy(
            ForecastPreparationRequest source,
            Long foodId,
            String unit,
            List<ForecastHistoryMonth> history
    ) {
        return new ForecastPreparationRequest(
                source.requestId(),
                source.contractVersion(),
                source.regionId(),
                foodId,
                unit,
                source.currency(),
                source.preparedAt(),
                source.forecastOrigin(),
                source.horizon(),
                source.forecastMonths(),
                history,
                source.diagnostics());
    }
}

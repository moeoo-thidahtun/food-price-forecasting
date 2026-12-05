package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
/**
 * These unit tests verify deterministic fingerprints. The package-private
 * request/response helpers are also reused by the PostgreSQL test to avoid
 * another test-support file.
 */
public class ForecastServiceTest {
    static final BigDecimal PRICE =
            new BigDecimal("1100.12345678901234567890123456789");

    @Test
    void fingerprintIgnoresRequestIdPreparationTimeAndDecimalScale() {
        ForecastPreparationRequest first = request(
                6L, new BigDecimal("1000.123456"),
                Instant.parse("2026-12-02T00:00:00Z"));

        ForecastPreparationRequest second = request(
                6L, new BigDecimal("1000.123456000"),
                Instant.parse("2026-12-03T00:00:00Z"));

        assertEquals(
                ForecastService.fingerprint(first, "production-v1"),
                ForecastService.fingerprint(second, "production-v1"));
    }

    @Test
    void changedHistoricalInputsChangeTheFingerprint() {
        ForecastPreparationRequest first = request(
                6L, new BigDecimal("1000"),
                Instant.parse("2026-12-02T00:00:00Z"));

        ForecastPreparationRequest second = request(
                6L, new BigDecimal("1001"),
                first.preparedAt());

        assertNotEquals(
                ForecastService.fingerprint(first, "production-v1"),
                ForecastService.fingerprint(second, "production-v1"));
    }

    @Test
    void modelRevisionAndSelectionAffectFingerprint() {
        ForecastPreparationRequest first = request(
                6L, new BigDecimal("1000"),
                Instant.parse("2026-12-02T00:00:00Z"));

        ForecastPreparationRequest otherRegion = request(
                7L, new BigDecimal("1000"),
                first.preparedAt());

        assertNotEquals(
                ForecastService.fingerprint(first, "production-v1"),
                ForecastService.fingerprint(first, "production-v2"));

        assertNotEquals(
                ForecastService.fingerprint(first, "production-v1"),
                ForecastService.fingerprint(otherRegion, "production-v1"));
    }

    static ForecastPreparationRequest request(
            Long regionId,
            BigDecimal firstPrice,
            Instant preparedAt
    ) {
        try {
            ForecastPreparationRequest original = JsonMapper.builder()
                    .build()
                    .readValue(
                            Files.readString(Path.of(
                                    "forecasting-service", "tests", "fixtures",
                                    "step2-prepared-request.json")),
                            ForecastPreparationRequest.class);

            var history = new ArrayList<>(original.history());
            ForecastHistoryMonth first = history.getFirst();

            history.set(0, new ForecastHistoryMonth(
                    first.month(),
                    firstPrice,
                    first.rainfallMm(),
                    first.conflictEvents(),
                    first.exchangeRate()));

            return new ForecastPreparationRequest(
                    UUID.randomUUID(),
                    original.contractVersion(),
                    regionId,
                    original.foodId(),
                    original.unit(),
                    original.currency(),
                    preparedAt,
                    original.forecastOrigin(),
                    original.horizon(),
                    original.forecastMonths(),
                    history,
                    original.diagnostics());

        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static ForecastResponse success(
            ForecastPreparationRequest request,
            boolean invalidSecondPrice
    ) {
        ForecastModelDetails model = new ForecastModelDetails(
                "ARIMAX",
                Map.of("order", "(1,1,1)"));

        var predictions = new ArrayList<ForecastMonthPrediction>();

        for (int index = 0; index < 3; index++) {
            predictions.add(new ForecastMonthPrediction(
                    request.forecastMonths().get(index),
                    invalidSecondPrice && index == 1
                            ? BigDecimal.ZERO : PRICE,
                    BigDecimal.ZERO,
                    new BigDecimal("2.5"),
                    new BigDecimal("2000.1234567890123456789")));
        }

        return new ForecastResponse(
                request.requestId(), request.contractVersion(),
                request.regionId(), request.foodId(),
                request.unit(), request.currency(),
                request.forecastOrigin(), request.horizon(),
                ForecastRunStatus.SUCCESS,
                request.preparedAt().plusSeconds(1),
                predictions,
                new ForecastModelInformation(model, model, model, model),
                null);
    }

    static ForecastResponse failed(ForecastPreparationRequest request) {
        return new ForecastResponse(
                request.requestId(), request.contractVersion(),
                request.regionId(), request.foodId(),
                request.unit(), request.currency(),
                request.forecastOrigin(), request.horizon(),
                ForecastRunStatus.FAILED,
                request.preparedAt().plusSeconds(1),
                List.of(),
                null,
                "Food-price forecasting failed. See service logs for details.");
    }
}

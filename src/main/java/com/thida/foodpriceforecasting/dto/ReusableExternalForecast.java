package com.thida.foodpriceforecasting.dto;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public record ReusableExternalForecast(
        List<ExternalFactorPrediction> forecasts,
        ExternalFactorModelInformation models
) {

    public ReusableExternalForecast {
        if (forecasts == null
                || forecasts.size() != Constants.FORECAST_HORIZON
                || forecasts.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(
                    "A reusable external forecast requires exactly "
                            + Constants.FORECAST_HORIZON + " predictions");
        }

        if (models == null) {
            throw new IllegalArgumentException(
                    "Reusable external model metadata is required");
        }

        forecasts = List.copyOf(forecasts);

        for (int index = 1; index < forecasts.size(); index++) {
            LocalDate expected = forecasts.get(index - 1)
                    .month().plusMonths(1);

            if (!expected.equals(forecasts.get(index).month())) {
                throw new IllegalArgumentException(
                        "Reusable external forecast months must be "
                                + "continuous and chronological");
            }
        }
    }

    public void validateMonths(List<LocalDate> forecastMonths) {
        List<LocalDate> suppliedMonths = forecasts.stream()
                .map(ExternalFactorPrediction::month)
                .toList();

        if (!suppliedMonths.equals(forecastMonths)) {
            throw new IllegalArgumentException(
                    "Reusable external forecast months must exactly "
                            + "match the requested forecast months");
        }
    }

    public static ReusableExternalForecast fromResponse(
            ForecastResponse response
    ) {
        if (response == null
                || response.status() != ForecastRunStatus.SUCCESS
                || response.models() == null) {
            throw new IllegalArgumentException(
                    "A complete SUCCESS response is required");
        }

        List<ExternalFactorPrediction> predictions =
                response.forecasts().stream()
                        .map(row -> new ExternalFactorPrediction(
                                row.month(),
                                row.rainfallMm(),
                                row.conflictEvents(),
                                row.exchangeRate()))
                        .toList();

        return new ReusableExternalForecast(
                predictions,
                new ExternalFactorModelInformation(
                        response.models().rainfall(),
                        response.models().conflict(),
                        response.models().exchangeRate()));
    }

    public void validateResponse(ForecastResponse response) {
        ReusableExternalForecast returned = fromResponse(response);

        if (!models.equals(returned.models())) {
            throw new IllegalStateException(
                    "Returned reusable external model metadata "
                            + "does not match the supplied bundle");
        }

        for (int index = 0; index < forecasts.size(); index++) {
            ExternalFactorPrediction expected = forecasts.get(index);
            ExternalFactorPrediction actual =
                    returned.forecasts().get(index);

            if (!expected.month().equals(actual.month())
                    || !sameNumber(
                    expected.rainfallMm(), actual.rainfallMm())
                    || !sameNumber(
                    expected.conflictEvents(),
                    actual.conflictEvents())
                    || !sameNumber(
                    expected.exchangeRate(), actual.exchangeRate())) {
                throw new IllegalStateException(
                        "Returned reusable external predictions "
                                + "do not match the supplied bundle");
            }
        }
    }

    private static boolean sameNumber(
            BigDecimal first,
            BigDecimal second
    ) {
        return first != null
                && second != null
                && first.compareTo(second) == 0;
    }
}


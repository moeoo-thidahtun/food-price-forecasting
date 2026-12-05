package com.thida.foodpriceforecasting.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/*
The training period is available through diagnostics.
forecastOrigin is the latest observed target month.
The service constructs the following three forecast months.
 */
public record ForecastPreparationRequest(
        UUID requestId,
        String contractVersion,
        Long regionId,
        Long foodId,
        String unit,
        String currency,
        Instant preparedAt,
        LocalDate forecastOrigin,
        int horizon,
        List<LocalDate> forecastMonths,
        List<ForecastHistoryMonth> history,
        ForecastPreparationDiagnostics diagnostics,

        @JsonInclude(JsonInclude.Include.NON_NULL)
        ReusableExternalForecast reusableExternalForecast
) {
    public ForecastPreparationRequest {
        forecastMonths = List.copyOf(forecastMonths);
        history = List.copyOf(history);

        if (reusableExternalForecast != null) {
            reusableExternalForecast.validateMonths(forecastMonths);
        }
    }

    // Preserve existing preparation, client and service constructor calls.
    public ForecastPreparationRequest(
            UUID requestId,
            String contractVersion,
            Long regionId,
            Long foodId,
            String unit,
            String currency,
            Instant preparedAt,
            LocalDate forecastOrigin,
            int horizon,
            List<LocalDate> forecastMonths,
            List<ForecastHistoryMonth> history,
            ForecastPreparationDiagnostics diagnostics
    ) {
        this(
                requestId,
                contractVersion,
                regionId,
                foodId,
                unit,
                currency,
                preparedAt,
                forecastOrigin,
                horizon,
                forecastMonths,
                history,
                diagnostics,
                null);
    }

    public ForecastPreparationRequest withReusableExternalForecast(
            ReusableExternalForecast bundle
    ) {
        return new ForecastPreparationRequest(
                requestId,
                contractVersion,
                regionId,
                foodId,
                unit,
                currency,
                preparedAt,
                forecastOrigin,
                horizon,
                forecastMonths,
                history,
                diagnostics,
                bundle);
    }
}

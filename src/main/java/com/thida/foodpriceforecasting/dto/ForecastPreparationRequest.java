package com.thida.foodpriceforecasting.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/*
The training period is available through diagnostics.
forecastOrigin is the latest observed target month.
The service will construct the three following forecast months and set horizon to three.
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
        ForecastPreparationDiagnostics diagnostics
) {
    public ForecastPreparationRequest {
        forecastMonths = List.copyOf(forecastMonths);
        history = List.copyOf(history);
    }
}

package com.thida.foodpriceforecasting.dto;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/*
The selection and origin fields allow Spring Boot to check that a response belongs to its request. generatedAt represents the model response’s generation time.
 */
public record ForecastResponse(
        UUID requestId,
        String contractVersion,
        Long regionId,
        Long foodId,
        String unit,
        String currency,
        LocalDate forecastOrigin,
        int horizon,
        ForecastRunStatus status,
        Instant generatedAt,
        List<ForecastMonthPrediction> forecasts,
        ForecastModelInformation models,
        String errorMessage
) {
    public ForecastResponse {
        forecasts = List.copyOf(forecasts);
    }
}

package com.thida.foodpriceforecasting.dto;

import com.thida.foodpriceforecasting.common.ForecastAvailabilityStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record SavedForecastResponse(
        Long regionId,
        Long foodId,
        String unit,
        String currency,
        LocalDate latestActualMonth,
        BigDecimal latestActualPrice,
        LocalDate forecastOrigin,
        Instant completedAt,
        ForecastAvailabilityStatus availabilityStatus,
        List<ForecastMonthPrediction> forecasts,
        String message
) {
    public SavedForecastResponse {
        forecasts = List.copyOf(forecasts);
    }
}

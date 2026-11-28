package com.thida.foodpriceforecasting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
public record ForecastMonthPrediction(
        LocalDate month,
        BigDecimal foodPrice,
        BigDecimal rainfallMm,
        BigDecimal conflictEvents,
        BigDecimal exchangeRate
) {

}

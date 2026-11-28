package com.thida.foodpriceforecasting.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.LocalDate;

/*
foodPrice may be null. The annotation explicitly includes that null in JSON.
Conflict values use BigDecimal because mean imputation can produce fractional values.
 */

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ForecastHistoryMonth(
        LocalDate month,
        BigDecimal foodPrice,
        BigDecimal rainfallMm,
        BigDecimal conflictEvents,
        BigDecimal exchangeRate
) {
}

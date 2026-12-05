package com.thida.foodpriceforecasting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ExternalFactorPrediction(
        LocalDate month,
        BigDecimal rainfallMm,
        BigDecimal conflictEvents,
        BigDecimal exchangeRate
) {

    public ExternalFactorPrediction {
        if (month == null || month.getDayOfMonth() != 1) {
            throw new IllegalArgumentException(
                    "External forecast month must be a first-of-month date");
        }

        requireNumber(rainfallMm, false, "rainfallMm");
        requireNumber(conflictEvents, false, "conflictEvents");
        requireNumber(exchangeRate, true, "exchangeRate");
    }

    private static void requireNumber(
            BigDecimal value,
            boolean strictlyPositive,
            String field
    ) {
        // BigDecimal cannot represent NaN or infinity.
        if (value == null
                || (strictlyPositive
                ? value.signum() <= 0
                : value.signum() < 0)) {
            throw new IllegalArgumentException(
                    field + (strictlyPositive
                            ? " must be strictly positive"
                            : " must be nonnegative"));
        }
    }
}


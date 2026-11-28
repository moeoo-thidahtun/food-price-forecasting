package com.thida.foodpriceforecasting.dto;

import java.math.BigDecimal;

/*
observedMean will contain the mean of actual external observations within the
selected training window, including when no imputation is needed.
 */
public record ExternalFactorPreparationDiagnostics(
        int observedCount,
        int imputedCount,
        BigDecimal observedMean
) {
}

package com.thida.foodpriceforecasting.dto;

import java.time.LocalDate;

/*
longestConsecutiveMissingGap counts calendar months with missing target prices.
dataAgeMonths measures calendar months between preparation and the latest observed target month.
 */
public record ForecastPreparationDiagnostics(
        LocalDate trainingStartMonth,
        LocalDate trainingEndMonth,
        int calendarMonthCount,
        int observedFoodPriceCount,
        int missingFoodPriceCount,
        int longestConsecutiveMissingGap,
        LocalDate latestObservedFoodPriceMonth,
        int dataAgeMonths,
        ExternalFactorPreparationDiagnostics rainfall,
        ExternalFactorPreparationDiagnostics conflict,
        ExternalFactorPreparationDiagnostics exchangeRate
) {
}

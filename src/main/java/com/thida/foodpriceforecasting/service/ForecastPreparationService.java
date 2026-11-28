package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.dto.ExternalFactorPreparationDiagnostics;
import com.thida.foodpriceforecasting.dto.ForecastHistoryMonth;
import com.thida.foodpriceforecasting.dto.ForecastPreparationDiagnostics;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastPreparationSelection;
import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import com.thida.foodpriceforecasting.entity.RegionalMonthlyConflict;
import com.thida.foodpriceforecasting.entity.RegionalMonthlyExchangeRate;
import com.thida.foodpriceforecasting.entity.RegionalMonthlyRainfall;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyConflictRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyExchangeRateRepository;
import com.thida.foodpriceforecasting.repository.RegionalMonthlyRainfallRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@Service
public class ForecastPreparationService {
    private final RegionRepository regions;
    private final FoodRepository foods;
    private final RegionalFoodPriceRepository foodPrices;
    private final RegionalMonthlyRainfallRepository rainfall;
    private final RegionalMonthlyConflictRepository conflict;
    private final RegionalMonthlyExchangeRateRepository exchangeRates;
    private final Clock clock;

    public ForecastPreparationService(
            RegionRepository regions,
            FoodRepository foods,
            RegionalFoodPriceRepository foodPrices,
            RegionalMonthlyRainfallRepository rainfall,
            RegionalMonthlyConflictRepository conflict,
            RegionalMonthlyExchangeRateRepository exchangeRates,
            @Qualifier("forecastPreparationClock") Clock clock
    ) {
        this.regions = regions;
        this.foods = foods;
        this.foodPrices = foodPrices;
        this.rainfall = rainfall;
        this.conflict = conflict;
        this.exchangeRates = exchangeRates;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ForecastPreparationRequest prepare(ForecastPreparationSelection selection) {
        validateSelection(selection);

        Long regionId = selection.regionId();
        Long foodId = selection.foodId();

        if (!regions.existsById(regionId)) {
            throw new ResourceNotFoundException("Region not found: " + regionId);
        }
        if (!foods.existsById(foodId)) {
            throw new ResourceNotFoundException("Food not found: " + foodId);
        }

        Instant preparedAt = clock.instant();
        YearMonth preparationMonth = YearMonth.from(preparedAt.atZone(clock.getZone()));

        String unit = selectUnit(selection);
        var bounds = foodPrices.findForecastHistoryBounds(regionId, foodId, unit);

        if (bounds == null || bounds.getFirstMonth() == null || bounds.getLatestMonth() == null) {
            throw new ValidationException(
                    "No food-price history exists for the selected region, food, and unit");
        }

        LocalDate firstObservedMonth = bounds.getFirstMonth();
        LocalDate latestObservedMonth = bounds.getLatestMonth();
        requireMonthlyDate(firstObservedMonth, "First food-price month");
        requireMonthlyDate(latestObservedMonth, "Latest food-price month");

        if (firstObservedMonth.isAfter(latestObservedMonth)) {
            throw new ValidationException("Food-price history has invalid date boundaries");
        }
        if (YearMonth.from(latestObservedMonth).isAfter(preparationMonth)) {
            throw new ValidationException(
                    "Latest food-price month is in the future: " + latestObservedMonth);
        }

        LocalDate earliestAllowedMonth =
                latestObservedMonth.minusMonths(Constants.FORECAST_MAX_TRAINING_MONTHS - 1L);
        LocalDate startMonth = firstObservedMonth.isAfter(earliestAllowedMonth)
                ? firstObservedMonth : earliestAllowedMonth;

        List<LocalDate> calendar = monthlyCalendar(startMonth, latestObservedMonth);

        Map<LocalDate, BigDecimal> targets = prepareTargets(
                foodPrices.findForecastHistory(
                        regionId, foodId, unit, startMonth, latestObservedMonth),
                unit,
                startMonth,
                latestObservedMonth
        );

        if (!targets.containsKey(latestObservedMonth)) {
            throw new ValidationException(
                    "Food-price history does not contain its latest reported month: "
                            + latestObservedMonth);
        }

        if (targets.size() < Constants.FORECAST_MIN_OBSERVED_MONTHS) {
            throw new ValidationException(
                    "Insufficient food-price history for region " + regionId
                            + ", food " + foodId + ", unit " + unit
                            + ": found " + targets.size()
                            + " actual observed months within "
                            + startMonth + " to " + latestObservedMonth
                            + "; at least " + Constants.FORECAST_MIN_OBSERVED_MONTHS
                            + " are required");
        }

        PreparedFactor preparedRainfall = prepareFactor(
                rainfall.findForecastHistory(regionId, startMonth, latestObservedMonth),
                RegionalMonthlyRainfall::getObservationMonth,
                RegionalMonthlyRainfall::getTotalRainfallMm,
                startMonth,
                latestObservedMonth,
                calendar.size(),
                "Rainfall",
                false
        );

        PreparedFactor preparedConflict = prepareFactor(
                conflict.findForecastHistory(regionId, startMonth, latestObservedMonth),
                RegionalMonthlyConflict::getObservationMonth,
                row -> BigDecimal.valueOf(row.getTotalEvents()),
                startMonth,
                latestObservedMonth,
                calendar.size(),
                "Conflict events",
                false
        );

        PreparedFactor preparedExchangeRate = prepareFactor(
                exchangeRates.findForecastHistory(regionId, startMonth, latestObservedMonth),
                RegionalMonthlyExchangeRate::getObservationMonth,
                RegionalMonthlyExchangeRate::getAverageExchangeRate,
                startMonth,
                latestObservedMonth,
                calendar.size(),
                "Exchange rate",
                true
        );

        List<ForecastHistoryMonth> history = new ArrayList<>(calendar.size());
        int currentMissingGap = 0;
        int longestMissingGap = 0;

        for (LocalDate month : calendar) {
            BigDecimal target = targets.get(month);

            if (target == null) {
                currentMissingGap++;
                longestMissingGap = Math.max(longestMissingGap, currentMissingGap);
            } else {
                currentMissingGap = 0;
            }

            history.add(new ForecastHistoryMonth(
                    month,
                    target,
                    preparedRainfall.valueAt(month),
                    preparedConflict.valueAt(month),
                    preparedExchangeRate.valueAt(month)
            ));
        }

        int dataAgeMonths = Math.toIntExact(ChronoUnit.MONTHS.between(
                YearMonth.from(latestObservedMonth), preparationMonth));

        var diagnostics = new ForecastPreparationDiagnostics(
                startMonth,
                latestObservedMonth,
                calendar.size(),
                targets.size(),
                calendar.size() - targets.size(),
                longestMissingGap,
                latestObservedMonth,
                dataAgeMonths,
                preparedRainfall.diagnostics(),
                preparedConflict.diagnostics(),
                preparedExchangeRate.diagnostics()
        );

        List<LocalDate> forecastMonths = new ArrayList<>(Constants.FORECAST_HORIZON);
        for (int step = 1; step <= Constants.FORECAST_HORIZON; step++) {
            forecastMonths.add(latestObservedMonth.plusMonths(step));
        }

        return new ForecastPreparationRequest(
                UUID.randomUUID(),
                Constants.FORECAST_CONTRACT_VERSION,
                regionId,
                foodId,
                unit,
                Constants.ACCEPTED_CURRENCY,
                preparedAt,
                latestObservedMonth,
                Constants.FORECAST_HORIZON,
                forecastMonths,
                history,
                diagnostics
        );
    }

    private void validateSelection(ForecastPreparationSelection selection) {
        if (selection == null) {
            throw new ValidationException("A forecasting selection is required");
        }
        if (selection.regionId() == null || selection.regionId() <= 0) {
            throw new ValidationException("Region ID must be positive");
        }
        if (selection.foodId() == null || selection.foodId() <= 0) {
            throw new ValidationException("Food ID must be positive");
        }
    }

    private String selectUnit(ForecastPreparationSelection selection) {
        List<String> availableUnits =
                foodPrices.findForecastUnits(selection.regionId(), selection.foodId());

        if (availableUnits.isEmpty()) {
            throw new ValidationException(
                    "No regional food-price records exist for the selected region and food");
        }

        for (String unit : availableUnits) {
            if (unit == null || unit.isBlank()) {
                throw new ValidationException(
                        "Stored food-price history contains a missing measurement unit");
            }
        }

        String requestedUnit = selection.unit();
        if (requestedUnit != null && !requestedUnit.isBlank()) {
            requestedUnit = requestedUnit.trim();
            if (!availableUnits.contains(requestedUnit)) {
                throw new ValidationException(
                        "Unit '" + requestedUnit
                                + "' is unavailable for the selected region and food. "
                                + "Available units: " + availableUnits);
            }
            return requestedUnit;
        }

        if (availableUnits.size() != 1) {
            throw new ValidationException(
                    "Multiple measurement units exist for the selected region and food. "
                            + "Select one of: " + availableUnits);
        }

        return availableUnits.getFirst();
    }

    private Map<LocalDate, BigDecimal> prepareTargets(
            List<RegionalFoodPrice> rows,
            String unit,
            LocalDate startMonth,
            LocalDate endMonth
    ) {
        Map<LocalDate, BigDecimal> values = new HashMap<>();

        for (RegionalFoodPrice row : rows) {
            if (row == null) {
                throw new ValidationException("Food-price query returned a null record");
            }
            if (!unit.equals(row.getUnit())) {
                throw new ValidationException(
                        "Food-price history contains inconsistent measurement units");
            }

            LocalDate month = row.getObservationMonth();
            requireWindowMonth(month, startMonth, endMonth, "Food price");
            BigDecimal price = row.getRepresentativePrice();
            requireValue(price, "Food price", month, true);

            if (values.putIfAbsent(month, price) != null) {
                throw new ValidationException("Duplicate food-price record for month " + month);
            }
        }

        return values;
    }

    private <T> PreparedFactor prepareFactor(
            List<T> rows,
            Function<T, LocalDate> monthReader,
            Function<T, BigDecimal> valueReader,
            LocalDate startMonth,
            LocalDate endMonth,
            int calendarMonthCount,
            String factorName,
            boolean requirePositive
    ) {
        Map<LocalDate, BigDecimal> observed = new HashMap<>();
        BigDecimal sum = BigDecimal.ZERO;

        for (T row : rows) {
            if (row == null) {
                throw new ValidationException(factorName + " query returned a null record");
            }

            LocalDate month = monthReader.apply(row);
            requireWindowMonth(month, startMonth, endMonth, factorName);
            BigDecimal value = valueReader.apply(row);
            requireValue(value, factorName, month, requirePositive);

            if (observed.putIfAbsent(month, value) != null) {
                throw new ValidationException(
                        "Duplicate " + factorName + " record for month " + month);
            }
            sum = sum.add(value);
        }

        if (observed.isEmpty()) {
            throw new ValidationException(
                    factorName + " has no observations within "
                            + startMonth + " to " + endMonth
                            + "; mean imputation cannot be calculated");
        }

        BigDecimal mean = sum.divide(
                BigDecimal.valueOf(observed.size()), MathContext.DECIMAL128);

        var diagnostics = new ExternalFactorPreparationDiagnostics(
                observed.size(),
                calendarMonthCount - observed.size(),
                mean
        );

        return new PreparedFactor(Map.copyOf(observed), mean, diagnostics);
    }

    private static List<LocalDate> monthlyCalendar(
            LocalDate startMonth,
            LocalDate endMonth
    ) {
        List<LocalDate> months = new ArrayList<>();
        for (LocalDate month = startMonth; !month.isAfter(endMonth); month = month.plusMonths(1)) {
            months.add(month);
        }
        return months;
    }

    private static void requireMonthlyDate(LocalDate month, String description) {
        if (month == null || month.getDayOfMonth() != 1) {
            throw new ValidationException(
                    description + " must be a non-null first-of-month date");
        }
    }

    private static void requireWindowMonth(
            LocalDate month,
            LocalDate startMonth,
            LocalDate endMonth,
            String description
    ) {
        requireMonthlyDate(month, description + " observation month");

        if (month.isBefore(startMonth) || month.isAfter(endMonth)) {
            throw new ValidationException(
                    description + " record lies outside the selected training window: " + month);
        }
    }

    private static void requireValue(
            BigDecimal value,
            String description,
            LocalDate month,
            boolean requirePositive
    ) {
        if (value == null) {
            throw new ValidationException(
                    description + " contains a null stored measurement for " + month);
        }

        if (value.signum() < 0 || (requirePositive && value.signum() == 0)) {
            String requirement = requirePositive ? "positive" : "nonnegative";
            throw new ValidationException(
                    description + " must be " + requirement + " for " + month);
        }
    }

    private record PreparedFactor(
            Map<LocalDate, BigDecimal> observed,
            BigDecimal mean,
            ExternalFactorPreparationDiagnostics diagnostics
    ) {
        BigDecimal valueAt(LocalDate month) {
            return observed.getOrDefault(month, mean);
        }
    }
}

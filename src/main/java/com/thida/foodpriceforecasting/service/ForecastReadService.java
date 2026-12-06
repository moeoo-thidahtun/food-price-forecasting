package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastAvailabilityStatus;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.dto.SavedForecastResponse;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.ForecastResultRepository;
import com.thida.foodpriceforecasting.repository.ForecastRunRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ForecastReadService {

    private final RegionRepository regions;
    private final FoodRepository foods;
    private final RegionalFoodPriceRepository actualPrices;
    private final ForecastRunRepository runs;
    private final ForecastResultRepository results;

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public SavedForecastResponse latest(
            Long regionId,
            Long foodId,
            String unit) {

        validateSelection(regionId, foodId, unit);
        String selectedUnit = unit.trim();

        if (!regions.existsById(regionId)) {
            throw new ResourceNotFoundException(
                    "Region not found: " + regionId);
        }

        if (!foods.existsById(foodId)) {
            throw new ResourceNotFoundException(
                    "Food not found: " + foodId);
        }

        RegionalFoodPrice actual = actualPrices
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByObservationMonthDesc(
                        regionId, foodId, selectedUnit)
                .orElse(null);

        if (actual != null) {
            validateActual(actual);
        }

        ForecastRun run = runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndStatusOrderByForecastOriginDescCompletedAtDescForecastRunIdDesc(
                        regionId,
                        foodId,
                        selectedUnit,
                        ForecastRunStatus.SUCCESS)
                .orElse(null);

        LocalDate latestActualMonth =
                actual == null ? null : actual.getObservationMonth();

        BigDecimal latestActualPrice =
                actual == null ? null : actual.getRepresentativePrice();

        if (run == null) {
            return new SavedForecastResponse(
                    regionId,
                    foodId,
                    selectedUnit,
                    Constants.ACCEPTED_CURRENCY,
                    latestActualMonth,
                    latestActualPrice,
                    null,
                    null,
                    ForecastAvailabilityStatus.UNAVAILABLE,
                    List.of(),
                    "No successful saved forecast is available for this selection.");
        }

        validateRun(run, latestActualMonth);

        List<ForecastMonthPrediction> predictions =
                results.findSavedPredictions(
                        run.getForecastRunId(),
                        ForecastRunStatus.SUCCESS);

        validatePredictions(run, predictions);

        boolean outdated =
                run.getForecastOrigin().isBefore(latestActualMonth);

        return new SavedForecastResponse(
                regionId,
                foodId,
                selectedUnit,
                Constants.ACCEPTED_CURRENCY,
                latestActualMonth,
                latestActualPrice,
                run.getForecastOrigin(),
                run.getCompletedAt(),
                outdated
                        ? ForecastAvailabilityStatus.OUTDATED
                        : ForecastAvailabilityStatus.AVAILABLE,
                predictions,
                outdated
                        ? "A newer actual food-price month is available. "
                        + "These forecasts use an older forecast origin."
                        : null);
    }

    private void validateSelection(
            Long regionId,
            Long foodId,
            String unit) {

        if (regionId == null || regionId <= 0) {
            throw new ValidationException(
                    "regionId must be a positive number");
        }

        if (foodId == null || foodId <= 0) {
            throw new ValidationException(
                    "foodId must be a positive number");
        }

        if (unit == null || unit.isBlank()) {
            throw new ValidationException("unit must not be blank");
        }
    }

    private void validateActual(RegionalFoodPrice actual) {
        if (!isMonthlyDate(actual.getObservationMonth())
                || !isPositive(actual.getRepresentativePrice())) {
            throw inconsistent("Invalid latest actual observation");
        }
    }

    private void validateRun(
            ForecastRun run,
            LocalDate latestActualMonth) {

        if (run.getForecastRunId() == null
                || run.getStatus() != ForecastRunStatus.SUCCESS
                || run.getHorizon() != Constants.FORECAST_HORIZON
                || !isMonthlyDate(run.getForecastOrigin())
                || run.getCompletedAt() == null) {
            throw inconsistent("Invalid successful run");
        }

        if (latestActualMonth == null) {
            throw inconsistent(
                    "A successful run exists without an actual observation");
        }

        if (run.getForecastOrigin().isAfter(latestActualMonth)) {
            throw inconsistent(
                    "Forecast origin is later than the latest actual observation");
        }
    }

    private void validatePredictions(
            ForecastRun run,
            List<ForecastMonthPrediction> predictions) {

        if (predictions == null
                || predictions.size() != Constants.FORECAST_HORIZON) {
            throw inconsistent(
                    "Expected exactly "
                            + Constants.FORECAST_HORIZON
                            + " complete monthly predictions for run "
                            + run.getForecastRunId());
        }

        for (int index = 0; index < Constants.FORECAST_HORIZON; index++) {
            ForecastMonthPrediction prediction = predictions.get(index);
            LocalDate expectedMonth =
                    run.getForecastOrigin().plusMonths(index + 1L);

            if (prediction == null
                    || !expectedMonth.equals(prediction.month())
                    || !isPositive(prediction.foodPrice())
                    || !isNonnegative(prediction.rainfallMm())
                    || !isNonnegative(prediction.conflictEvents())
                    || !isPositive(prediction.exchangeRate())) {
                throw inconsistent(
                        "Invalid prediction for "
                                + expectedMonth
                                + " in run "
                                + run.getForecastRunId());
            }
        }
    }

    private boolean isMonthlyDate(LocalDate date) {
        return date != null && date.getDayOfMonth() == 1;
    }

    // BigDecimal cannot represent NaN or infinity.
    private boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private boolean isNonnegative(BigDecimal value) {
        return value != null && value.signum() >= 0;
    }

    private IllegalStateException inconsistent(String detail) {
        return new IllegalStateException(
                "Inconsistent saved forecast data: " + detail);
    }
}

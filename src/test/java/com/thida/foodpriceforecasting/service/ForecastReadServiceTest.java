package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastAvailabilityStatus;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.ForecastResultRepository;
import com.thida.foodpriceforecasting.repository.ForecastRunRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ForecastReadServiceTest {

    private static final Long REGION_ID = 1L;
    private static final Long FOOD_ID = 145L;
    private static final Long RUN_ID = 10L;
    private static final String UNIT = "KG";
    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 10, 1);
    private static final Instant COMPLETED =
            Instant.parse("2026-11-01T10:00:00Z");

    @Mock
    private RegionRepository regions;

    @Mock
    private FoodRepository foods;

    @Mock
    private RegionalFoodPriceRepository actualPrices;

    @Mock
    private ForecastRunRepository runs;

    @Mock
    private ForecastResultRepository results;

    private ForecastReadService service;

    @BeforeEach
    void setUp() {
        service = new ForecastReadService(
                regions, foods, actualPrices, runs, results);
    }

    @Test
    void returnsAvailableForecastWithoutChangingPrecision() {
        ForecastRun run = successfulRun();
        selection(ORIGIN, run);
        List<ForecastMonthPrediction> predictions = predictions();

        when(results.findSavedPredictions(
                RUN_ID, ForecastRunStatus.SUCCESS))
                .thenReturn(predictions);

        var response = service.latest(REGION_ID, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.AVAILABLE,
                response.availabilityStatus());
        assertEquals(Constants.ACCEPTED_CURRENCY, response.currency());
        assertEquals(ORIGIN, response.latestActualMonth());
        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(COMPLETED, response.completedAt());
        assertNull(response.message());
        assertEquals(predictions, response.forecasts());
        assertEquals(
                new BigDecimal("1234.123456789012345678901"),
                response.forecasts().getFirst().foodPrice());

        verify(runs)
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndStatusOrderByForecastOriginDescCompletedAtDescForecastRunIdDesc(
                        REGION_ID, FOOD_ID, UNIT,
                        ForecastRunStatus.SUCCESS);
    }

    @Test
    void retainsOriginalPredictionsWhenOutdated() {
        ForecastRun run = successfulRun();
        selection(ORIGIN.plusMonths(1), run);
        List<ForecastMonthPrediction> predictions = predictions();

        when(results.findSavedPredictions(
                RUN_ID, ForecastRunStatus.SUCCESS))
                .thenReturn(predictions);

        var response = service.latest(REGION_ID, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.OUTDATED,
                response.availabilityStatus());
        assertEquals(ORIGIN.plusMonths(1), response.latestActualMonth());
        assertEquals(ORIGIN, response.forecastOrigin());
        assertEquals(predictions, response.forecasts());
        assertNotNull(response.message());
    }

    @Test
    void returnsUnavailableWhenThereIsNoSuccessfulRun() {
        selection(ORIGIN, null);

        var response = service.latest(REGION_ID, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.UNAVAILABLE,
                response.availabilityStatus());
        assertEquals(ORIGIN, response.latestActualMonth());
        assertNotNull(response.latestActualPrice());
        assertNull(response.forecastOrigin());
        assertNull(response.completedAt());
        assertTrue(response.forecasts().isEmpty());
        assertNotNull(response.message());
        verifyNoInteractions(results);
    }

    @Test
    void returnsUnavailableWithoutActualObservationsOrSuccessfulRun() {
        selection(null, null);

        var response = service.latest(REGION_ID, FOOD_ID, UNIT);

        assertEquals(
                ForecastAvailabilityStatus.UNAVAILABLE,
                response.availabilityStatus());
        assertNull(response.latestActualMonth());
        assertNull(response.latestActualPrice());
        assertTrue(response.forecasts().isEmpty());
        verifyNoInteractions(results);
    }

    @Test
    void rejectsSuccessfulRunWithoutAnActualObservation() {
        selection(null, successfulRun());

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));

        verifyNoInteractions(results);
    }

    @Test
    void rejectsForecastOriginLaterThanLatestActualMonth() {
        selection(ORIGIN.minusMonths(1), successfulRun());

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));

        verifyNoInteractions(results);
    }

    @Test
    void rejectsSuccessfulRunWithoutCompletionTime() {
        ForecastRun run = successfulRun();
        run.setCompletedAt(null);
        selection(ORIGIN, run);

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));

        verifyNoInteractions(results);
    }

    @Test
    void rejectsIncompletePredictions() {
        selection(ORIGIN, successfulRun());

        when(results.findSavedPredictions(
                RUN_ID, ForecastRunStatus.SUCCESS))
                .thenReturn(predictions().subList(
                        0, Constants.FORECAST_HORIZON - 1));

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));
    }

    @Test
    void rejectsWrongOrUnorderedForecastMonths() {
        selection(ORIGIN, successfulRun());
        List<ForecastMonthPrediction> predictions =
                new ArrayList<>(predictions());

        ForecastMonthPrediction first = predictions.getFirst();
        predictions.set(0, predictions.get(1));
        predictions.set(1, first);

        when(results.findSavedPredictions(
                RUN_ID, ForecastRunStatus.SUCCESS))
                .thenReturn(predictions);

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void rejectsInvalidPredictionValues(int field) {
        selection(ORIGIN, successfulRun());

        List<ForecastMonthPrediction> predictions =
                new ArrayList<>(predictions());

        ForecastMonthPrediction first = predictions.getFirst();

        predictions.set(0, new ForecastMonthPrediction(
                first.month(),
                field == 0 ? BigDecimal.ZERO : first.foodPrice(),
                field == 1
                        ? BigDecimal.ONE.negate() : first.rainfallMm(),
                field == 2
                        ? BigDecimal.ONE.negate() : first.conflictEvents(),
                field == 3 ? BigDecimal.ZERO : first.exchangeRate()));

        when(results.findSavedPredictions(
                RUN_ID, ForecastRunStatus.SUCCESS))
                .thenReturn(predictions);

        assertThrows(
                IllegalStateException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));
    }

    @Test
    void trimsUnitBeforeRepositoryQueries() {
        selection(ORIGIN, null);

        var response = service.latest(REGION_ID, FOOD_ID, " KG ");

        assertEquals(UNIT, response.unit());

        verify(actualPrices)
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByObservationMonthDesc(
                        REGION_ID, FOOD_ID, UNIT);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void rejectsInvalidRegionId(long regionId) {
        assertThrows(
                ValidationException.class,
                () -> service.latest(regionId, FOOD_ID, UNIT));

        verifyNoInteractions(
                regions, foods, actualPrices, runs, results);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void rejectsInvalidFoodId(long foodId) {
        assertThrows(
                ValidationException.class,
                () -> service.latest(REGION_ID, foodId, UNIT));

        verifyNoInteractions(
                regions, foods, actualPrices, runs, results);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   "})
    void rejectsBlankUnit(String unit) {
        assertThrows(
                ValidationException.class,
                () -> service.latest(REGION_ID, FOOD_ID, unit));

        verifyNoInteractions(
                regions, foods, actualPrices, runs, results);
    }

    @Test
    void rejectsUnknownRegion() {
        when(regions.existsById(REGION_ID)).thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));

        verifyNoInteractions(foods, actualPrices, runs, results);
    }

    @Test
    void rejectsUnknownFood() {
        when(regions.existsById(REGION_ID)).thenReturn(true);
        when(foods.existsById(FOOD_ID)).thenReturn(false);

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.latest(REGION_ID, FOOD_ID, UNIT));

        verifyNoInteractions(actualPrices, runs, results);
    }

    private void selection(
            LocalDate actualMonth,
            ForecastRun run) {

        when(regions.existsById(REGION_ID)).thenReturn(true);
        when(foods.existsById(FOOD_ID)).thenReturn(true);

        RegionalFoodPrice actual = null;

        if (actualMonth != null) {
            actual = new RegionalFoodPrice();
            actual.setObservationMonth(actualMonth);
            actual.setRepresentativePrice(
                    new BigDecimal("1200.123456"));
        }

        when(actualPrices
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByObservationMonthDesc(
                        REGION_ID, FOOD_ID, UNIT))
                .thenReturn(Optional.ofNullable(actual));

        when(runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndStatusOrderByForecastOriginDescCompletedAtDescForecastRunIdDesc(
                        REGION_ID, FOOD_ID, UNIT,
                        ForecastRunStatus.SUCCESS))
                .thenReturn(Optional.ofNullable(run));
    }

    private ForecastRun successfulRun() {
        ForecastRun run = new ForecastRun();
        run.setForecastRunId(RUN_ID);
        run.setStatus(ForecastRunStatus.SUCCESS);
        run.setForecastOrigin(ORIGIN);
        run.setCompletedAt(COMPLETED);
        run.setHorizon(Constants.FORECAST_HORIZON);
        return run;
    }

    private List<ForecastMonthPrediction> predictions() {
        List<ForecastMonthPrediction> predictions = new ArrayList<>();

        for (int index = 0; index < Constants.FORECAST_HORIZON; index++) {
            predictions.add(new ForecastMonthPrediction(
                    ORIGIN.plusMonths(index + 1L),
                    new BigDecimal("1234.123456789012345678901")
                            .add(BigDecimal.valueOf(index)),
                    new BigDecimal("22.123456789"),
                    new BigDecimal("2.5"),
                    new BigDecimal("2100.9876543210987654321")));
        }

        return predictions;
    }
}
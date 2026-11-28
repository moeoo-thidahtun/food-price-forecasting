package com.thida.foodpriceforecasting.service;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ForecastPreparationServiceTest {
    private static final Long REGION_ID = 10L;
    private static final Long FOOD_ID = 145L;
    private static final String UNIT = "KG";

    private static final LocalDate END = LocalDate.of(2026, 10, 1);
    private static final LocalDate START = END.minusMonths(35);
    private static final Instant PREPARED_AT = Instant.parse("2026-11-22T20:00:00Z");

    private final RegionRepository regions = mock(RegionRepository.class);
    private final FoodRepository foods = mock(FoodRepository.class);
    private final RegionalFoodPriceRepository prices =
            mock(RegionalFoodPriceRepository.class);
    private final RegionalMonthlyRainfallRepository rainfall =
            mock(RegionalMonthlyRainfallRepository.class);
    private final RegionalMonthlyConflictRepository conflict =
            mock(RegionalMonthlyConflictRepository.class);
    private final RegionalMonthlyExchangeRateRepository exchangeRates =
            mock(RegionalMonthlyExchangeRateRepository.class);

    private ForecastPreparationService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                PREPARED_AT,
                ZoneId.of("America/Los_Angeles")
        );

        service = new ForecastPreparationService(
                regions,
                foods,
                prices,
                rainfall,
                conflict,
                exchangeRates,
                clock
        );
    }

    @Test
    void preparesSelectedSeriesAndCompleteRequest() {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);

        ForecastPreparationRequest request = prepare();

        assertNotNull(request.requestId());
        assertEquals("1.0", request.contractVersion());
        assertEquals(REGION_ID, request.regionId());
        assertEquals(FOOD_ID, request.foodId());
        assertEquals(UNIT, request.unit());
        assertEquals("MMK", request.currency());
        assertEquals(PREPARED_AT, request.preparedAt());
        assertEquals(END, request.forecastOrigin());
        assertEquals(3, request.horizon());
        assertEquals(List.of(
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2027, 1, 1)
        ), request.forecastMonths());

        assertEquals(36, request.history().size());
        assertEquals(START, request.history().getFirst().month());
        assertEquals(END, request.history().getLast().month());

        var diagnostics = request.diagnostics();
        assertEquals(START, diagnostics.trainingStartMonth());
        assertEquals(END, diagnostics.trainingEndMonth());
        assertEquals(36, diagnostics.calendarMonthCount());
        assertEquals(36, diagnostics.observedFoodPriceCount());
        assertEquals(0, diagnostics.missingFoodPriceCount());
        assertEquals(0, diagnostics.longestConsecutiveMissingGap());
        assertEquals(END, diagnostics.latestObservedFoodPriceMonth());
        assertEquals(1, diagnostics.dataAgeMonths());

        assertEquals(36, diagnostics.rainfall().observedCount());
        assertEquals(0, diagnostics.rainfall().imputedCount());
        assertDecimal("10", diagnostics.rainfall().observedMean());

        assertEquals(36, diagnostics.conflict().observedCount());
        assertEquals(0, diagnostics.conflict().imputedCount());
        assertDecimal("2", diagnostics.conflict().observedMean());

        assertEquals(36, diagnostics.exchangeRate().observedCount());
        assertEquals(0, diagnostics.exchangeRate().imputedCount());
        assertDecimal("2000", diagnostics.exchangeRate().observedMean());

        verify(regions).existsById(REGION_ID);
        verify(foods).existsById(FOOD_ID);
        verify(prices).findForecastUnits(REGION_ID, FOOD_ID);
        verify(prices).findForecastHistoryBounds(REGION_ID, FOOD_ID, UNIT);
        verify(prices).findForecastHistory(REGION_ID, FOOD_ID, UNIT, START, END);
    }

    @Test
    void alignsUnorderedRowsIntoChronologicalCalendar() {
        List<RegionalFoodPrice> targetRows = priceRows(START, END);
        List<RegionalMonthlyRainfall> rainfallRows = rainfallRows(START, END);

        Collections.reverse(targetRows);
        Collections.reverse(rainfallRows);

        arrangeTargets(START, END, targetRows);
        arrangeCompleteFactors(START, END);
        when(rainfall.findForecastHistory(REGION_ID, START, END))
                .thenReturn(rainfallRows);

        var request = prepare();

        for (int index = 0; index < request.history().size(); index++) {
            var month = request.history().get(index);
            assertEquals(START.plusMonths(index), month.month());
            assertDecimal("1000", month.foodPrice());
            assertDecimal("10", month.rainfallMm());
            assertDecimal("2", month.conflictEvents());
            assertDecimal("2000", month.exchangeRate());
        }
    }

    @Test
    void limitsHistoryToLatest120CalendarMonths() {
        LocalDate firstAvailable = LocalDate.of(2010, 1, 1);
        LocalDate windowStart = LocalDate.of(2016, 11, 1);

        arrangeTargets(firstAvailable, END, priceRows(windowStart, END));
        arrangeCompleteFactors(windowStart, END);

        var request = prepare();

        assertEquals(120, request.history().size());
        assertEquals(windowStart, request.history().getFirst().month());
        assertEquals(END, request.history().getLast().month());
        assertEquals(120, request.diagnostics().observedFoodPriceCount());

        verify(prices).findForecastHistory(
                REGION_ID, FOOD_ID, UNIT, windowStart, END);
        verify(rainfall).findForecastHistory(REGION_ID, windowStart, END);
        verify(conflict).findForecastHistory(REGION_ID, windowStart, END);
        verify(exchangeRates).findForecastHistory(REGION_ID, windowStart, END);
    }

    @Test
    void preservesMissingTargetsAndReportsConsecutiveGap() {
        LocalDate start = END.minusMonths(37);
        LocalDate firstMissing = start.plusMonths(10);
        LocalDate secondMissing = start.plusMonths(11);

        List<RegionalFoodPrice> rows = priceRows(start, END);
        rows.removeIf(row -> row.getObservationMonth().equals(firstMissing)
                || row.getObservationMonth().equals(secondMissing));

        arrangeTargets(start, END, rows);
        arrangeCompleteFactors(start, END);

        var request = prepare();

        assertEquals(38, request.history().size());
        assertEquals(36, request.diagnostics().observedFoodPriceCount());
        assertEquals(2, request.diagnostics().missingFoodPriceCount());
        assertEquals(2, request.diagnostics().longestConsecutiveMissingGap());

        assertNull(request.history().get(10).foodPrice());
        assertNull(request.history().get(11).foodPrice());
        assertDecimal("1000", request.history().get(9).foodPrice());
        assertDecimal("1000", request.history().get(12).foodPrice());

        assertEquals(36, rows.size());
        assertTrue(rows.stream()
                .allMatch(row -> row.getRepresentativePrice() != null));
        verify(prices, never()).save(any(RegionalFoodPrice.class));
    }

    @Test
    void retainsLongGapsWhenThereAre36ActualObservations() {
        LocalDate start = END.minusMonths(119);
        List<RegionalFoodPrice> rows = priceRows(start, END);

        // Keep one early observation and the final 35 observations.
        rows.removeIf(row ->
                row.getObservationMonth().isAfter(start)
                        && row.getObservationMonth().isBefore(END.minusMonths(34)));

        arrangeTargets(start, END, rows);
        arrangeCompleteFactors(start, END);

        var request = prepare();

        assertEquals(120, request.history().size());
        assertEquals(36, request.diagnostics().observedFoodPriceCount());
        assertEquals(84, request.diagnostics().missingFoodPriceCount());
        assertEquals(84, request.diagnostics().longestConsecutiveMissingGap());
        assertNull(request.history().get(1).foodPrice());
    }

    @Test
    void imputesEachExternalFactorFromItsOwnObservedValues() {
        arrangeTargets(START, END, priceRows(START, END));

        when(rainfall.findForecastHistory(REGION_ID, START, END))
                .thenReturn(List.of(
                        rainfallRow(START, "10"),
                        rainfallRow(END, "30")
                ));
        when(conflict.findForecastHistory(REGION_ID, START, END))
                .thenReturn(List.of(
                        conflictRow(START, 0),
                        conflictRow(END, 3)
                ));
        when(exchangeRates.findForecastHistory(REGION_ID, START, END))
                .thenReturn(List.of(
                        exchangeRateRow(START, "1000"),
                        exchangeRateRow(END, "3000")
                ));

        var request = prepare();
        var missingExternalMonth = request.history().get(1);

        assertDecimal("20", missingExternalMonth.rainfallMm());
        assertDecimal("1.5", missingExternalMonth.conflictEvents());
        assertDecimal("2000", missingExternalMonth.exchangeRate());
        assertDecimal("1000", missingExternalMonth.foodPrice());

        assertDecimal("10", request.history().getFirst().rainfallMm());
        assertDecimal("30", request.history().getLast().rainfallMm());
        assertDecimal("0", request.history().getFirst().conflictEvents());

        var diagnostics = request.diagnostics();
        assertEquals(2, diagnostics.rainfall().observedCount());
        assertEquals(34, diagnostics.rainfall().imputedCount());
        assertDecimal("20", diagnostics.rainfall().observedMean());
        assertEquals(34, diagnostics.conflict().imputedCount());
        assertDecimal("1.5", diagnostics.conflict().observedMean());
        assertEquals(34, diagnostics.exchangeRate().imputedCount());
        assertDecimal("2000", diagnostics.exchangeRate().observedMean());
    }

    @ParameterizedTest
    @ValueSource(strings = {"rainfall", "conflict", "exchangeRate"})
    void rejectsAnEntirelyMissingExternalFactor(String factor) {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);

        switch (factor) {
            case "rainfall" ->
                    when(rainfall.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of());
            case "conflict" ->
                    when(conflict.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of());
            case "exchangeRate" ->
                    when(exchangeRates.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of());
            default -> throw new IllegalArgumentException(factor);
        }

        var error = assertThrows(ValidationException.class, this::prepare);
        assertTrue(error.getMessage().contains("has no observations"));
    }

    @Test
    void rejects35ObservedMonthsEvenWhenCalendarSpans36Months() {
        List<RegionalFoodPrice> rows = priceRows(START, END);
        rows.remove(10);
        arrangeTargets(START, END, rows);

        var error = assertThrows(ValidationException.class, this::prepare);

        assertTrue(error.getMessage().contains("found 35"));
        assertTrue(error.getMessage().contains("at least 36"));
        verifyNoInteractions(rainfall, conflict, exchangeRates);
    }

    @Test
    void requiresExplicitUnitWhenMultipleUnitsExist() {
        arrangeTargets(START, END, priceRows(START, END));
        when(prices.findForecastUnits(REGION_ID, FOOD_ID))
                .thenReturn(List.of("KG", "100 KG"));

        var error = assertThrows(ValidationException.class, this::prepare);

        assertTrue(error.getMessage().contains("Multiple measurement units"));
        verify(prices, never()).findForecastHistoryBounds(any(), any(), any());
    }

    @Test
    void usesExplicitUnitWhenMultipleUnitsExist() {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);
        when(prices.findForecastUnits(REGION_ID, FOOD_ID))
                .thenReturn(List.of("KG", "100 KG"));

        var request = service.prepare(
                new ForecastPreparationSelection(REGION_ID, FOOD_ID, "KG"));

        assertEquals("KG", request.unit());
        verify(prices).findForecastHistory(REGION_ID, FOOD_ID, "KG", START, END);
    }

    @Test
    void rejectsUnavailableUnit() {
        arrangeTargets(START, END, priceRows(START, END));

        var error = assertThrows(ValidationException.class, () ->
                service.prepare(
                        new ForecastPreparationSelection(REGION_ID, FOOD_ID, "L")));

        assertTrue(error.getMessage().contains("unavailable"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "duplicate", "zero", "negative", "nullValue",
            "wrongUnit", "midMonth", "outsideWindow"
    })
    void rejectsInvalidTargetRecords(String problem) {
        List<RegionalFoodPrice> rows = priceRows(START, END);
        RegionalFoodPrice first = rows.getFirst();

        switch (problem) {
            case "duplicate" -> rows.add(priceRow(START, "1000"));
            case "zero" -> first.setRepresentativePrice(BigDecimal.ZERO);
            case "negative" ->
                    first.setRepresentativePrice(new BigDecimal("-1"));
            case "nullValue" -> first.setRepresentativePrice(null);
            case "wrongUnit" -> first.setUnit("L");
            case "midMonth" -> first.setObservationMonth(START.plusDays(1));
            case "outsideWindow" ->
                    first.setObservationMonth(START.minusMonths(1));
            default -> throw new IllegalArgumentException(problem);
        }

        arrangeTargets(START, END, rows);

        assertThrows(ValidationException.class, this::prepare);
        verifyNoInteractions(rainfall, conflict, exchangeRates);
    }

    @ParameterizedTest
    @ValueSource(strings = {"rainfall", "conflict", "exchangeRate"})
    void rejectsDuplicateExternalMonths(String factor) {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);

        switch (factor) {
            case "rainfall" ->
                    when(rainfall.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(
                                    rainfallRow(START, "10"),
                                    rainfallRow(START, "20")
                            ));
            case "conflict" ->
                    when(conflict.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(
                                    conflictRow(START, 1),
                                    conflictRow(START, 2)
                            ));
            case "exchangeRate" ->
                    when(exchangeRates.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(
                                    exchangeRateRow(START, "1000"),
                                    exchangeRateRow(START, "2000")
                            ));
            default -> throw new IllegalArgumentException(factor);
        }

        var error = assertThrows(ValidationException.class, this::prepare);
        assertTrue(error.getMessage().contains("Duplicate"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "negativeRainfall", "negativeConflict",
            "zeroExchangeRate", "nullRainfall"
    })
    void rejectsInvalidExternalMeasurements(String problem) {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);

        switch (problem) {
            case "negativeRainfall" ->
                    when(rainfall.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(rainfallRow(START, "-1")));
            case "negativeConflict" ->
                    when(conflict.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(conflictRow(START, -1)));
            case "zeroExchangeRate" ->
                    when(exchangeRates.findForecastHistory(REGION_ID, START, END))
                            .thenReturn(List.of(exchangeRateRow(START, "0")));
            case "nullRainfall" -> {
                var row = rainfallRow(START, "1");
                row.setTotalRainfallMm(null);
                when(rainfall.findForecastHistory(REGION_ID, START, END))
                        .thenReturn(List.of(row));
            }
            default -> throw new IllegalArgumentException(problem);
        }

        assertThrows(ValidationException.class, this::prepare);
    }

    @Test
    void rejectsExternalRecordAfterTargetCutoff() {
        arrangeTargets(START, END, priceRows(START, END));
        arrangeCompleteFactors(START, END);

        when(rainfall.findForecastHistory(REGION_ID, START, END))
                .thenReturn(List.of(
                        rainfallRow(START, "10"),
                        rainfallRow(END.plusMonths(1), "999999")
                ));

        var error = assertThrows(ValidationException.class, this::prepare);

        assertTrue(error.getMessage().contains("outside the selected training window"));
        verify(rainfall).findForecastHistory(REGION_ID, START, END);
    }

    @Test
    void reportsAgeWithoutRejectingAnOlderSeriesThatHasEnoughObservations() {
        LocalDate oldEnd = LocalDate.of(2022, 3, 1);
        LocalDate oldStart = oldEnd.minusMonths(35);

        arrangeTargets(oldStart, oldEnd, priceRows(oldStart, oldEnd));
        arrangeCompleteFactors(oldStart, oldEnd);

        var request = prepare();

        assertEquals(oldEnd, request.forecastOrigin());
        assertEquals(56, request.diagnostics().dataAgeMonths());
        assertEquals(List.of(
                LocalDate.of(2022, 4, 1),
                LocalDate.of(2022, 5, 1),
                LocalDate.of(2022, 6, 1)
        ), request.forecastMonths());
    }

    @Test
    void rejectsFutureFoodPriceMonth() {
        LocalDate futureEnd = LocalDate.of(2026, 12, 1);
        LocalDate futureStart = futureEnd.minusMonths(35);

        arrangeTargets(futureStart, futureEnd, priceRows(futureStart, futureEnd));

        var error = assertThrows(ValidationException.class, this::prepare);

        assertTrue(error.getMessage().contains("in the future"));
    }

    @Test
    void rejectsInvalidSelectionBeforeQueryingRepositories() {
        assertThrows(ValidationException.class, () -> service.prepare(null));
        assertThrows(ValidationException.class, () ->
                service.prepare(new ForecastPreparationSelection(null, FOOD_ID, null)));
        assertThrows(ValidationException.class, () ->
                service.prepare(new ForecastPreparationSelection(0L, FOOD_ID, null)));
        assertThrows(ValidationException.class, () ->
                service.prepare(new ForecastPreparationSelection(REGION_ID, null, null)));
        assertThrows(ValidationException.class, () ->
                service.prepare(new ForecastPreparationSelection(REGION_ID, -1L, null)));

        verifyNoInteractions(regions, foods, prices, rainfall, conflict, exchangeRates);
    }

    @Test
    void rejectsUnknownRegion() {
        when(regions.existsById(REGION_ID)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, this::prepare);

        verifyNoInteractions(foods, prices, rainfall, conflict, exchangeRates);
    }

    @Test
    void rejectsUnknownFood() {
        when(regions.existsById(REGION_ID)).thenReturn(true);
        when(foods.existsById(FOOD_ID)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, this::prepare);

        verifyNoInteractions(prices, rainfall, conflict, exchangeRates);
    }

    private ForecastPreparationRequest prepare() {
        return service.prepare(
                new ForecastPreparationSelection(REGION_ID, FOOD_ID, null));
    }

    private void arrangeTargets(
            LocalDate firstAvailable,
            LocalDate latestAvailable,
            List<RegionalFoodPrice> rows
    ) {
        when(regions.existsById(REGION_ID)).thenReturn(true);
        when(foods.existsById(FOOD_ID)).thenReturn(true);
        when(prices.findForecastUnits(REGION_ID, FOOD_ID))
                .thenReturn(List.of(UNIT));

        var bounds = mock(RegionalFoodPriceRepository.ForecastHistoryBounds.class);
        when(bounds.getFirstMonth()).thenReturn(firstAvailable);
        when(bounds.getLatestMonth()).thenReturn(latestAvailable);
        when(prices.findForecastHistoryBounds(REGION_ID, FOOD_ID, UNIT))
                .thenReturn(bounds);

        LocalDate cutoff = latestAvailable.minusMonths(119);
        LocalDate windowStart = firstAvailable.isAfter(cutoff)
                ? firstAvailable : cutoff;

        when(prices.findForecastHistory(
                REGION_ID, FOOD_ID, UNIT, windowStart, latestAvailable))
                .thenReturn(rows);
    }

    private void arrangeCompleteFactors(LocalDate start, LocalDate end) {
        when(rainfall.findForecastHistory(REGION_ID, start, end))
                .thenReturn(rainfallRows(start, end));

        List<RegionalMonthlyConflict> conflictRows = new ArrayList<>();
        List<RegionalMonthlyExchangeRate> exchangeRows = new ArrayList<>();

        for (LocalDate month = start; !month.isAfter(end); month = month.plusMonths(1)) {
            conflictRows.add(conflictRow(month, 2));
            exchangeRows.add(exchangeRateRow(month, "2000"));
        }

        when(conflict.findForecastHistory(REGION_ID, start, end))
                .thenReturn(conflictRows);
        when(exchangeRates.findForecastHistory(REGION_ID, start, end))
                .thenReturn(exchangeRows);
    }

    private static List<RegionalFoodPrice> priceRows(LocalDate start, LocalDate end) {
        List<RegionalFoodPrice> rows = new ArrayList<>();
        for (LocalDate month = start; !month.isAfter(end); month = month.plusMonths(1)) {
            rows.add(priceRow(month, "1000"));
        }
        return rows;
    }

    private static RegionalFoodPrice priceRow(LocalDate month, String value) {
        var row = new RegionalFoodPrice();
        row.setObservationMonth(month);
        row.setRepresentativePrice(new BigDecimal(value));
        row.setUnit(UNIT);
        return row;
    }

    private static List<RegionalMonthlyRainfall> rainfallRows(
            LocalDate start,
            LocalDate end
    ) {
        List<RegionalMonthlyRainfall> rows = new ArrayList<>();
        for (LocalDate month = start; !month.isAfter(end); month = month.plusMonths(1)) {
            rows.add(rainfallRow(month, "10"));
        }
        return rows;
    }

    private static RegionalMonthlyRainfall rainfallRow(LocalDate month, String value) {
        var row = new RegionalMonthlyRainfall();
        row.setObservationMonth(month);
        row.setTotalRainfallMm(new BigDecimal(value));
        return row;
    }

    private static RegionalMonthlyConflict conflictRow(LocalDate month, long value) {
        var row = new RegionalMonthlyConflict();
        row.setObservationMonth(month);
        row.setTotalEvents(value);
        row.setTotalFatalities(0);
        return row;
    }

    private static RegionalMonthlyExchangeRate exchangeRateRow(
            LocalDate month,
            String value
    ) {
        var row = new RegionalMonthlyExchangeRate();
        row.setObservationMonth(month);
        row.setAverageExchangeRate(new BigDecimal(value));
        return row;
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}

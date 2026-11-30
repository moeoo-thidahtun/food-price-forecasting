import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.entity.*;
import com.thida.foodpriceforecasting.repository.*;
import com.thida.foodpriceforecasting.service.ForecastPreparationService;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import static org.mockito.Mockito.*;

/** Offline fixture generator: executes the unchanged Step 2 service with
 * controlled repository data, then serializes its actual return value using
 * Jackson 3, as used by the supplied Step 2 PostgreSQL tests. No Spring startup,
 * database connection, forecasting, or production source modifications.
 */
public class ExportStep2Fixture {
    public static void main(String[] args) throws Exception {
        var regions = mock(RegionRepository.class);
        var foods = mock(FoodRepository.class);
        var prices = mock(RegionalFoodPriceRepository.class);
        var rain = mock(RegionalMonthlyRainfallRepository.class);
        var conflict = mock(RegionalMonthlyConflictRepository.class);
        var exchange = mock(RegionalMonthlyExchangeRateRepository.class);
        LocalDate end = LocalDate.of(2026, 10, 1);
        LocalDate start = end.minusMonths(36);
        when(regions.existsById(10L)).thenReturn(true);
        when(foods.existsById(145L)).thenReturn(true);
        when(prices.findForecastUnits(10L, 145L)).thenReturn(List.of("KG"));
        var bounds = mock(RegionalFoodPriceRepository.ForecastHistoryBounds.class);
        when(bounds.getFirstMonth()).thenReturn(start);
        when(bounds.getLatestMonth()).thenReturn(end);
        when(prices.findForecastHistoryBounds(10L, 145L, "KG")).thenReturn(bounds);
        List<RegionalFoodPrice> targets = new ArrayList<>();
        List<RegionalMonthlyRainfall> rains = new ArrayList<>();
        List<RegionalMonthlyConflict> conflicts = new ArrayList<>();
        List<RegionalMonthlyExchangeRate> exchanges = new ArrayList<>();
        for (int i = 0; i < 37; i++) {
            if (i == 12) continue; // One target gap and one gap in each factor.
            LocalDate month = start.plusMonths(i);
            var p = new RegionalFoodPrice();
            p.setObservationMonth(month);
            p.setUnit("KG");
            p.setRepresentativePrice(new BigDecimal("1000.123456"));
            targets.add(p);
            var r = new RegionalMonthlyRainfall();
            r.setObservationMonth(month);
            r.setTotalRainfallMm(new BigDecimal("10.125"));
            rains.add(r);
            var c = new RegionalMonthlyConflict();
            c.setObservationMonth(month);
            c.setTotalEvents(i % 2 == 0 ? 2 : 3);
            conflicts.add(c);
            var e = new RegionalMonthlyExchangeRate();
            e.setObservationMonth(month);
            e.setAverageExchangeRate(new BigDecimal("2000.12345678901234567890123456789"));
            exchanges.add(e);
        }
        when(prices.findForecastHistory(10L, 145L, "KG", start, end)).thenReturn(targets);
        when(rain.findForecastHistory(10L, start, end)).thenReturn(rains);
        when(conflict.findForecastHistory(10L, start, end)).thenReturn(conflicts);
        when(exchange.findForecastHistory(10L, start, end)).thenReturn(exchanges);
        var clock = Clock.fixed(Instant.parse("2026-11-22T20:00:00Z"),
                                ZoneId.of("America/Los_Angeles"));
        var service = new ForecastPreparationService(regions, foods, prices,
                                                     rain, conflict, exchange, clock);
        var request = service.prepare(new ForecastPreparationSelection(10L, 145L, null));
        var mapper = JsonMapper.builder().disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
        Path output = Path.of(args[0]);
        Files.createDirectories(output);
        Files.writeString(output.resolve("step2-prepared-request.json"),
                          mapper.writerWithDefaultPrettyPrinter().writeValueAsString(request));
        // A DTO compatibility example, explicitly a failure, never fake predictions.
        var failure = new ForecastResponse(request.requestId(), "1.0", 10L, 145L,
                "KG", "MMK", end, 3, ForecastRunStatus.FAILED, clock.instant(),
                List.of(), null, "Contract test failure example; no model was executed.");
        Files.writeString(output.resolve("java-failed-response.json"),
                          mapper.writerWithDefaultPrettyPrinter().writeValueAsString(failure));
        System.out.println("Exported actual Step 2 request: " + request.history().size()
                + " calendar months, " + request.diagnostics().observedFoodPriceCount()
                + " observed prices, requestId=" + request.requestId());
    }
}

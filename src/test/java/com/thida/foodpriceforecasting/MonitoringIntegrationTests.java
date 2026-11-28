package com.thida.foodpriceforecasting;

import com.thida.foodpriceforecasting.dto.WfpCsvImportResult;
import com.thida.foodpriceforecasting.repository.*;
import com.thida.foodpriceforecasting.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest
@AutoConfigureMockMvc
class MonitoringIntegrationTests  extends IsolatedH2TestSupport{
    @Autowired CsvImportService importer;
    @Autowired MonitoringAggregationService aggregation;
    @Autowired WfpFoodPriceRepository raw;
    @Autowired RegionRepository regions;
    @Autowired RegionalFoodPriceRepository monthly;
    @Autowired SpikeDetectionRepository spikes;
    @Autowired MockMvc mvc;

    @TempDir Path temp;

    @Test
    void importsIdempotentlySeparatesUnitsAndServesChronologicalMonitoring()
            throws Exception {

        Path markets = temp.resolve("markets.csv");
        Path prices = temp.resolve("prices.csv");

        Files.writeString(
                markets,
                "market_id,market,admin1,admin2,latitude,longitude\n"
                        + "977,Market A,Rakhine,Town,20.68,92.44\n"
                        + "978,Market B,Rakhine,Town,20.87,92.53\n");

        String header =
                "date,admin1,market_id,commodity,commodity_id,category,"
                        + "unit,priceflag,pricetype,currency,price\n";

        Files.writeString(
                prices,
                header
                        + "2024-01-15,Rakhine,977,Rice (low quality),145,"
                        + "cereals and tubers,KG,actual,Retail,MMK,100\n"
                        + "2024-01-15,Rakhine,978,Rice (low quality),145,"
                        + "cereals and tubers,KG,actual,Retail,MMK,200\n"
                        + "2024-02-15,Rakhine,977,Rice (low quality),145,"
                        + "cereals and tubers,KG,actual,Retail,MMK,180\n"
                        + "2024-02-15,Rakhine,977,Rice (low quality),145,"
                        + "cereals and tubers,50 KG,actual,Retail,MMK,9000\n"
                        + "2024-04-15,Rakhine,977,Rice (low quality),145,"
                        + "cereals and tubers,KG,actual,Retail,MMK,360\n"
                        + "2024-01-15,Rakhine,977,Eggs (local),430,"
                        + "\"meat, fish and eggs\",10 pcs,actual,Retail,MMK,50\n"
                        + "2024-01-15,Rakhine,977,Salt,185,"
                        + "miscellaneous,KG,actual,Retail,MMK,50\n");

        assertThat(importer.importFiles(markets, prices)).isEqualTo(6);
        assertThat(importer.importFiles(markets, prices)).isZero();
        assertThat(raw.count()).isEqualTo(6);

        assertThat(aggregation.rebuild()).isEqualTo(5);

        aggregation.rebuild();

        assertThat(monthly.count()).isEqualTo(5);
        assertThat(spikes.count()).isEqualTo(5);

        Long regionId =
                regions.findAll().getFirst().getRegionId();

        var records = monthly.monitoring(regionId, 145L);

        assertThat(records).hasSize(4);

        assertThat(records.getFirst().getRepresentativePrice())
                .isEqualByComparingTo("150");

        var feb = records.stream()
                .filter(record ->
                        record.getObservationMonth()
                                .equals(LocalDate.of(2024, 2, 1))
                                && record.getUnit().equals("KG"))
                .findFirst()
                .orElseThrow();

        assertThat(feb.getPercentageChange())
                .isEqualByComparingTo("20");

        assertThat(feb.getSpike()).isTrue();

        assertThat(records.getLast().getPercentageChange()).isNull();

        assertThat(
                monthly.monitoring(regionId, 430L)
                        .getFirst().getUnit())
                .isEqualTo("10 pcs");

        var response = mvc.perform(
                        get("/api/monitoring")
                                .param("regionId", regionId.toString())
                                .param("foodId", "145"))
                .andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(200);

        assertThat(response.getContentAsString()).contains(
                "\"month\":\"2024-01\"",
                "\"representativePrice\":150",
                "\"spike\":true");

        for (String path :
                new String[]{"/api/regions", "/api/foods"}) {
            assertThat(
                    mvc.perform(get(path))
                            .andReturn()
                            .getResponse()
                            .getStatus())
                    .isEqualTo(200);
        }

        assertThat(mvc.perform(
                        get("/api/monitoring?regionId=999999&foodId=145"))
                .andReturn().getResponse().getStatus())
                .isEqualTo(404);

        assertThat(mvc.perform(
                        get("/api/monitoring?regionId=bad&foodId=145"))
                .andReturn().getResponse().getStatus())
                .isEqualTo(400);

        assertThat(mvc.perform(
                        get("/api/monitoring?foodId=145"))
                .andReturn().getResponse().getStatus())
                .isEqualTo(400);

        assertThat(mvc.perform(
                        get("/api/monitoring?regionId=-1&foodId=145"))
                .andReturn().getResponse().getStatus())
                .isEqualTo(400);

        // A refreshed snapshot corrects the existing observation.
        Files.writeString(
                prices,
                header
                        + "2024-01-15,Rakhine,977,Rice (low quality),145,"
                        + "cereals and tubers,KG,actual,Retail,MMK,999\n");

        WfpCsvImportResult correction =
                importer.importPricesWithResult(prices);

        assertThat(correction.newObservations()).isZero();
        assertThat(correction.updatedObservations()).isEqualTo(1);
        assertThat(raw.count()).isEqualTo(6);

        var corrected = raw.findAll().stream()
                .filter(price ->
                        price.getMarket().getMarketId().equals(977L)
                                && price.getFood().getFoodId().equals(145L)
                                && price.getObservationDate()
                                .equals(LocalDate.of(2024, 1, 15))
                                && price.getUnit().equals("KG"))
                .findFirst()
                .orElseThrow();

        assertThat(corrected.getPrice())
                .isEqualByComparingTo("999");

        // Identical observations are skipped.
        WfpCsvImportResult repeated =
                importer.importPricesWithResult(prices);

        assertThat(repeated.newObservations()).isZero();
        assertThat(repeated.updatedObservations()).isZero();

        // The original integer method still reports new rows only.
        assertThat(importer.importFiles(markets, prices)).isZero();
        assertThat(raw.count()).isEqualTo(6);

        // Rebuilding incorporates the correction.
        assertThat(aggregation.rebuild()).isEqualTo(5);

        assertThat(
                monthly.monitoring(regionId, 145L)
                        .getFirst().getRepresentativePrice())
                .isNotEqualByComparingTo("150");
    }

    @Test
    void handlesZeroMissingMonthsDecreasesAndConfigurableThreshold() {
        var calculator =
                new SpikeCalculator(new BigDecimal("25"));

        LocalDate january = LocalDate.of(2024, 1, 1);

        assertThat(calculator.change(
                january.plusMonths(1),
                BigDecimal.TEN,
                january,
                BigDecimal.ZERO))
                .isNull();

        assertThat(calculator.change(
                january.plusMonths(2),
                BigDecimal.TEN,
                january,
                BigDecimal.ONE))
                .isNull();

        assertThat(calculator.isSpike(new BigDecimal("20"))).isFalse();
        assertThat(calculator.isSpike(new BigDecimal("25"))).isTrue();
        assertThat(calculator.isSpike(new BigDecimal("-25"))).isFalse();

        assertThat(calculator.change(
                january.plusMonths(1),
                new BigDecimal("75"),
                january,
                new BigDecimal("100")))
                .isEqualByComparingTo("-25");
    }
}

package com.thida.foodpriceforecasting;

import com.thida.foodpriceforecasting.repository.*;
import com.thida.foodpriceforecasting.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.*;

@AutoConfigureMockMvc
@SpringBootTest(
        properties = "spring.datasource.url=jdbc:h2:mem:realwfp;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@EnabledIfSystemProperty(named = "wfp.realData", matches = "true")
class RealWfpDataTests {
    @Autowired CsvImportService importer;
    @Autowired MonitoringAggregationService aggregation;
    @Autowired RegionRepository regions;
    @Autowired FoodRepository foods;
    @Autowired WfpFoodPriceRepository raw;
    @Autowired RegionalFoodPriceRepository monthly;
    @Autowired MockMvc mvc;

    @Test
    void servesRealWfpMonitoringDataWithoutDuplicates() throws Exception {
        Path markets = Path.of(System.getProperty("wfp.markets"));
        Path prices = Path.of(System.getProperty("wfp.prices"));
        int imported = importer.importFiles(markets, prices);
        assertThat(imported).isPositive();
        assertThat(foods.count()).isEqualTo(5);
        assertThat(importer.importFiles(markets, prices)).isZero();
        assertThat(raw.count()).isEqualTo(imported);
        int aggregated = aggregation.rebuild();
        assertThat(aggregated).isPositive();
        Long regionId = regions.findAll().stream().filter(r -> r.getRegionName().equals("Kachin"))
                .findFirst().orElseThrow().getRegionId();
        var records = monthly.monitoring(regionId, 145L);
        assertThat(records).isNotEmpty();
        assertThat(records.getFirst().getUnit()).isEqualTo("KG");
        var response = mvc.perform(get("/api/monitoring").param("regionId", regionId.toString()).param("foodId", "145"))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("2008-01", "representativePrice", "percentageChange");
        System.out.println("REAL_WFP_VERIFIED raw=" + imported + " monthly=" + aggregated
                + " KachinId=" + regionId + " HTTP=" + response.getStatus()
                + " sample=" + response.getContentAsString().substring(0, Math.min(450, response.getContentAsString().length())));
    }
}

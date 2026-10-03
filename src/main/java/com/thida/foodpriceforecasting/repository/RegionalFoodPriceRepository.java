package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface RegionalFoodPriceRepository extends JpaRepository<RegionalFoodPrice, Long> {
    interface MonitoringRow {
        LocalDate getObservationMonth();
        BigDecimal getRepresentativePrice();
        String getUnit();
        BigDecimal getPercentageChange();
        boolean getSpike();
    }

    @Query("""
        select rfp.observationMonth as observationMonth, rfp.representativePrice as representativePrice,
               rfp.unit as unit, sd.percentageChange as percentageChange, sd.spike as spike
        from RegionalFoodPrice rfp join SpikeDetection sd
          on sd.region = rfp.region and sd.food = rfp.food
          and sd.observationMonth = rfp.observationMonth and sd.unit = rfp.unit
        where rfp.region.regionId = :regionId and rfp.food.foodId = :foodId
        order by rfp.observationMonth, rfp.unit
        """)
    List<MonitoringRow> monitoring(@Param("regionId") Long regionId, @Param("foodId") Long foodId);
}


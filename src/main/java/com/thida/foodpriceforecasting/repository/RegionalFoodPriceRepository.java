package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalFoodPrice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface RegionalFoodPriceRepository extends JpaRepository<RegionalFoodPrice, Long> {
//    interface MonitoringRow {
//        LocalDate getObservationMonth();
//        BigDecimal getRepresentativePrice();
//        String getUnit();
//        BigDecimal getPercentageChange();
//        boolean getSpike();
//    }
//
//    @Query("""
//        select rfp.observationMonth as observationMonth, rfp.representativePrice as representativePrice,
//               rfp.unit as unit, sd.percentageChange as percentageChange, sd.spike as spike
//        from RegionalFoodPrice rfp join SpikeDetection sd
//          on sd.region = rfp.region and sd.food = rfp.food
//          and sd.observationMonth = rfp.observationMonth and sd.unit = rfp.unit
//        where rfp.region.regionId = :regionId and rfp.food.foodId = :foodId
//        order by rfp.observationMonth, rfp.unit
//        """)
//    List<MonitoringRow> monitoring(@Param("regionId") Long regionId, @Param("foodId") Long foodId);

    interface MonitoringRow {
        LocalDate getObservationMonth();
        BigDecimal getRepresentativePrice();
        String getUnit();
        BigDecimal getPercentageChange();
        boolean getSpike();
    }

    interface ForecastHistoryBounds {
        LocalDate getFirstMonth();
        LocalDate getLatestMonth();
    }

    @Query("""
        select rfp.observationMonth as observationMonth,
               rfp.representativePrice as representativePrice,
               rfp.unit as unit,
               sd.percentageChange as percentageChange,
               sd.spike as spike
        from RegionalFoodPrice rfp join SpikeDetection sd
          on sd.region = rfp.region and sd.food = rfp.food
          and sd.observationMonth = rfp.observationMonth
          and sd.unit = rfp.unit
        where rfp.region.regionId = :regionId
          and rfp.food.foodId = :foodId
        order by rfp.observationMonth, rfp.unit
        """)
    List<MonitoringRow> monitoring(
            @Param("regionId") Long regionId,
            @Param("foodId") Long foodId
    );

    @Query("""
        select distinct price.unit
        from RegionalFoodPrice price
        where price.region.regionId = :regionId
          and price.food.foodId = :foodId
        order by price.unit
        """)
    List<String> findForecastUnits(
            @Param("regionId") Long regionId,
            @Param("foodId") Long foodId
    );

    @Query("""
        select min(price.observationMonth) as firstMonth,
               max(price.observationMonth) as latestMonth
        from RegionalFoodPrice price
        where price.region.regionId = :regionId
          and price.food.foodId = :foodId
          and price.unit = :unit
        """)
    ForecastHistoryBounds findForecastHistoryBounds(
            @Param("regionId") Long regionId,
            @Param("foodId") Long foodId,
            @Param("unit") String unit
    );

    @Query("""
        select price
        from RegionalFoodPrice price
        where price.region.regionId = :regionId
          and price.food.foodId = :foodId
          and price.unit = :unit
          and price.observationMonth between :startMonth and :endMonth
        order by price.observationMonth
        """)
    List<RegionalFoodPrice> findForecastHistory(
            @Param("regionId") Long regionId,
            @Param("foodId") Long foodId,
            @Param("unit") String unit,
            @Param("startMonth") LocalDate startMonth,
            @Param("endMonth") LocalDate endMonth
    );
}


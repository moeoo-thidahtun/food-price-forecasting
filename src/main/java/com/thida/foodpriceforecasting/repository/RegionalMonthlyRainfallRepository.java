package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalMonthlyRainfall;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface RegionalMonthlyRainfallRepository extends JpaRepository<RegionalMonthlyRainfall, Long> {
    @Query("""
        select rainfall
        from RegionalMonthlyRainfall rainfall
        where rainfall.region.regionId = :regionId
          and rainfall.observationMonth between :startMonth and :endMonth
        order by rainfall.observationMonth
        """)
    List<RegionalMonthlyRainfall> findForecastHistory(
            @Param("regionId") Long regionId,
            @Param("startMonth") LocalDate startMonth,
            @Param("endMonth") LocalDate endMonth
    );
}

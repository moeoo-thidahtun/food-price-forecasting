package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalMonthlyExchangeRate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface RegionalMonthlyExchangeRateRepository extends JpaRepository<RegionalMonthlyExchangeRate, Long> {
    @Query("""
        select exchangeRate
        from RegionalMonthlyExchangeRate exchangeRate
        where exchangeRate.region.regionId = :regionId
          and exchangeRate.observationMonth between :startMonth and :endMonth
        order by exchangeRate.observationMonth
        """)
    List<RegionalMonthlyExchangeRate> findForecastHistory(
            @Param("regionId") Long regionId,
            @Param("startMonth") LocalDate startMonth,
            @Param("endMonth") LocalDate endMonth
    );
}

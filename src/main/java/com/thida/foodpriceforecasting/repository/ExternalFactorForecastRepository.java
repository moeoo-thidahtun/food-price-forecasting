package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ExternalFactorForecast;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ExternalFactorForecastRepository extends JpaRepository<ExternalFactorForecast, Long>{
    @Query("""
        select forecast
        from ExternalFactorForecast forecast
        where forecast.ownerRun.forecastRunId = :ownerRunId
        order by forecast.forecastMonth
        """)
    List<ExternalFactorForecast> findForOwner(
            @Param("ownerRunId") Long ownerRunId);
}

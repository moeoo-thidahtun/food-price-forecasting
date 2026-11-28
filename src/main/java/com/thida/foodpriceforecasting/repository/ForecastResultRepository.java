package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ForecastResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
public interface ForecastResultRepository extends JpaRepository<ForecastResult, Long> {
    @Query("""
        select result
        from ForecastResult result
        where result.forecastRun.forecastRunId = :forecastRunId
        order by result.forecastMonth
        """)
    List<ForecastResult> findForRun(
            @Param("forecastRunId") Long forecastRunId
    );
}

package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.entity.ForecastResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ForecastResultRepository
        extends JpaRepository<ForecastResult, Long> {

    @Query("""
        select result
        from ForecastResult result
        where result.forecastRun.forecastRunId = :forecastRunId
        order by result.forecastMonth
        """)
    List<ForecastResult> findForRun(
            @Param("forecastRunId") Long forecastRunId);

    @Query("""
        select new com.thida.foodpriceforecasting.dto.ForecastMonthPrediction(
            result.forecastMonth,
            result.predictedFoodPrice,
            external.predictedRainfallMm,
            external.predictedConflictEvents,
            external.predictedExchangeRate
        )
        from ForecastResult result
        join result.forecastRun run
        join run.externalForecastRun owner
        join ExternalFactorForecast external
          on external.ownerRun = owner
          and external.forecastMonth = result.forecastMonth
        where run.forecastRunId = :forecastRunId
          and owner.status = :ownerStatus
          and owner.externalForecastRun = owner
          and owner.region = run.region
          and owner.forecastOrigin = run.forecastOrigin
          and owner.horizon = run.horizon
          and (
              select count(savedExternal)
              from ExternalFactorForecast savedExternal
              where savedExternal.ownerRun = owner
          ) = run.horizon
        order by result.forecastMonth
        """)
    List<ForecastMonthPrediction> findSavedPredictions(
            @Param("forecastRunId") Long forecastRunId,
            @Param("ownerStatus") ForecastRunStatus ownerStatus);
}

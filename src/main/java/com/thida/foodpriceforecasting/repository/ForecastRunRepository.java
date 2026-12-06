package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ForecastRunRepository
        extends JpaRepository<ForecastRun, Long> {

    Optional<ForecastRun> findByRequestId(UUID requestId);

    @Override
    @EntityGraph(attributePaths = {
            "region", "food", "externalForecastRun"
    })
    Optional<ForecastRun> findById(Long id);

    Optional<ForecastRun>
    findFirstByInputFingerprintAndStatusOrderByForecastRunIdDesc(
            String inputFingerprint,
            ForecastRunStatus status);

    Optional<ForecastRun>
    findFirstByRetryGroupIdOrderByAttemptNumberDesc(UUID retryGroupId);

    Optional<ForecastRun>
    findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndForecastOriginAndRetryGroupIdIsNotNullOrderByForecastRunIdDesc(
            Long regionId,
            Long foodId,
            String unit,
            LocalDate forecastOrigin);

    Optional<ForecastRun>
    findFirstByRegion_RegionIdAndFood_FoodIdAndUnitOrderByForecastOriginDescForecastRunIdDesc(
            Long regionId,
            Long foodId,
            String unit);

    Optional<ForecastRun>
    findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndStatusOrderByForecastOriginDescCompletedAtDescForecastRunIdDesc(
            Long regionId,
            Long foodId,
            String unit,
            ForecastRunStatus status);

    List<ForecastRun> findByStatus(ForecastRunStatus status);

    @EntityGraph(attributePaths = {
            "region", "food", "externalForecastRun"
    })
    List<ForecastRun>
    findByExternalInputFingerprintAndStatusOrderByForecastRunIdAsc(
            String externalInputFingerprint,
            ForecastRunStatus status);

    @EntityGraph(attributePaths = {
            "region", "food", "externalForecastRun"
    })
    @Query("""
        select run
        from ForecastRun run
        where run.externalInputFingerprint = :fingerprint
          and run.status = :status
          and run.externalForecastRun = run
          and (
              select count(external)
              from ExternalFactorForecast external
              where external.ownerRun = run
          ) = run.horizon
          and (
              select count(result)
              from ForecastResult result
              where result.forecastRun = run
          ) = run.horizon
        """)
    Optional<ForecastRun> findExternalForecastOwner(
            @Param("fingerprint") String fingerprint,
            @Param("status") ForecastRunStatus status);

    @EntityGraph(attributePaths = {"region", "food"})
    @Query("""
        select run
        from ForecastRun run
        where run.status = :status
          and run.retryable = true
          and run.failedAt is not null
          and run.retryGroupId is not null
          and run.nextRetryAt is not null
          and run.nextRetryAt <= :now
          and run.attemptNumber < :maxAttempts
          and not exists (
              select newer.forecastRunId
              from ForecastRun newer
              where newer.region = run.region
                and newer.food = run.food
                and newer.unit = run.unit
                and (
                    newer.forecastOrigin > run.forecastOrigin
                    or (
                        newer.forecastOrigin = run.forecastOrigin
                        and newer.forecastRunId > run.forecastRunId
                    )
                )
          )
        order by run.nextRetryAt, run.forecastRunId
        """)
    List<ForecastRun> findDueRetries(
            @Param("status") ForecastRunStatus status,
            @Param("now") Instant now,
            @Param("maxAttempts") int maxAttempts);

    @Modifying
    @Transactional
    @Query("""
        update ForecastRun run
        set run.nextRetryAt = null
        where run.region.regionId = :regionId
          and run.food.foodId = :foodId
          and run.unit = :unit
          and run.forecastOrigin < :latestMonth
          and run.nextRetryAt is not null
        """)
    int clearSupersededRetries(
            @Param("regionId") Long regionId,
            @Param("foodId") Long foodId,
            @Param("unit") String unit,
            @Param("latestMonth") LocalDate latestMonth);

    @Modifying
    @Transactional
    @Query("""
        update ForecastRun run
        set run.nextRetryAt = null
        where run.forecastRunId = :runId
          and run.nextRetryAt is not null
        """)
    int clearPendingRetry(@Param("runId") Long runId);
}
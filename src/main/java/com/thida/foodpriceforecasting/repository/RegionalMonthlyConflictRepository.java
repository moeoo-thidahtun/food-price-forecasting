package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalMonthlyConflict;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface RegionalMonthlyConflictRepository extends JpaRepository<RegionalMonthlyConflict, Long> {
    @Query("""
        select conflict
        from RegionalMonthlyConflict conflict
        where conflict.region.regionId = :regionId
          and conflict.observationMonth between :startMonth and :endMonth
        order by conflict.observationMonth
        """)
    List<RegionalMonthlyConflict> findForecastHistory(
            @Param("regionId") Long regionId,
            @Param("startMonth") LocalDate startMonth,
            @Param("endMonth") LocalDate endMonth
    );
}

package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ForecastRun;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ForecastRunRepository extends JpaRepository<ForecastRun, Long> {
    Optional<ForecastRun> findByRequestId(UUID requestId);
}

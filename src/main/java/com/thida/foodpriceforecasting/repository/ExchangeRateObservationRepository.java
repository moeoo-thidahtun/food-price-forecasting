package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ExchangeRateObservation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExchangeRateObservationRepository extends JpaRepository<ExchangeRateObservation, Long> {
}

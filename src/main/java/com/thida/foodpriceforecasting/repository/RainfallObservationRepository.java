package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RainfallObservation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RainfallObservationRepository extends JpaRepository<RainfallObservation, Long> {
}

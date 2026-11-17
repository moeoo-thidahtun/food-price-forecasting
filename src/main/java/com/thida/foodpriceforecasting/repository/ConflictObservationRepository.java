package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ConflictObservation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConflictObservationRepository extends JpaRepository<ConflictObservation, Long> {
}

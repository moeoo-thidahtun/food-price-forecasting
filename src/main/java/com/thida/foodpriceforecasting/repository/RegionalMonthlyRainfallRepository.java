package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalMonthlyRainfall;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RegionalMonthlyRainfallRepository extends JpaRepository<RegionalMonthlyRainfall, Long> {
}

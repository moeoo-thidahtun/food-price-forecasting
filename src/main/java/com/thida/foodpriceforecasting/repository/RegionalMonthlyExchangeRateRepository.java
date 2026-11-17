package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionalMonthlyExchangeRate;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RegionalMonthlyExchangeRateRepository extends JpaRepository<RegionalMonthlyExchangeRate, Long> {
}

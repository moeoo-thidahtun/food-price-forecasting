package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.WfpFoodPrice;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WfpFoodPriceRepository extends JpaRepository<WfpFoodPrice, Long> {
}


package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.Market;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MarketRepository extends JpaRepository<Market,Long> {
}

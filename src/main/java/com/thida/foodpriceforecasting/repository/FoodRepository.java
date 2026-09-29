package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.Food;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FoodRepository extends JpaRepository<Food, Long> {
}

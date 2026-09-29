package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.Region;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RegionRepository extends JpaRepository<Region, Long> {
}

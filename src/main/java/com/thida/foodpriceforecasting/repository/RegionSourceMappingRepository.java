package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.RegionSourceMapping;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RegionSourceMappingRepository extends JpaRepository<RegionSourceMapping, Long> {
}

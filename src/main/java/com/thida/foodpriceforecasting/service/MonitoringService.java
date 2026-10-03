package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.dto.FoodResponse;
import com.thida.foodpriceforecasting.dto.MonitoringResponse;
import com.thida.foodpriceforecasting.dto.RegionResponse;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.repository.FoodRepository;
import com.thida.foodpriceforecasting.repository.RegionRepository;
import com.thida.foodpriceforecasting.repository.RegionalFoodPriceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MonitoringService {
    private final RegionRepository regionRepository;
    private final FoodRepository foodRepository;
    private final RegionalFoodPriceRepository regionalFoodPriceRepository;

    public List<RegionResponse> getRegions(){
        return regionRepository.findAll(Sort.by("regionName"))
                .stream()
                .map(r -> new RegionResponse(
                        r.getRegionId(),
                        r.getRegionName()))
                .toList();
    }

    public List<FoodResponse> getFoods() {
        return foodRepository.findAll(Sort.by("foodName"))
                .stream()
                .map(f -> new FoodResponse(
                        f.getFoodId(),
                        f.getFoodName(),
                        f.getFoodCategory()))
                .toList();
    }

    public List<MonitoringResponse> getMonitoring(Long regionId, Long foodId) {
        validateIds(regionId, foodId);

        if (!regionRepository.existsById(regionId)){
            throw new ResourceNotFoundException("Region not found");
        }
        if (!foodRepository.existsById(foodId)){
            throw new ResourceNotFoundException("Food not found");
        }

        return regionalFoodPriceRepository.monitoring(regionId, foodId)
                .stream()
                .map(row -> new MonitoringResponse(
                        row.getObservationMonth().toString().substring(0, 7),
                        row.getRepresentativePrice(),
                        row.getUnit(),
                        row.getPercentageChange(),
                        row.getSpike()))
                .toList();
    }

    private void validateIds(Long regionId, Long foodId) {
        if (regionId==null || foodId == null || regionId <= 0 || foodId <= 0){
            throw new ValidationException("IDs must be positive");
        }
    }

}

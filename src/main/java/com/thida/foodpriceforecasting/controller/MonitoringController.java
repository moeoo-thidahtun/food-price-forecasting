package com.thida.foodpriceforecasting.controller;

import com.thida.foodpriceforecasting.dto.FoodResponse;
import com.thida.foodpriceforecasting.dto.MonitoringResponse;
import com.thida.foodpriceforecasting.dto.RegionResponse;
import com.thida.foodpriceforecasting.repository.*;
import com.thida.foodpriceforecasting.service.MonitoringService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MonitoringController {
    private final MonitoringService monitoringService;

    @GetMapping("/regions")
    public List<RegionResponse> getRegions() {
        return monitoringService.getRegions();
    }

    @GetMapping("/foods")
    public List<FoodResponse> getFoods() {
        return monitoringService.getFoods();
    }

    @GetMapping("/monitoring")
    @Transactional(readOnly = true)
    public List<MonitoringResponse> monitoring(@RequestParam Long regionId, @RequestParam Long foodId) {
        return monitoringService.getMonitoring(regionId, foodId);
    }

}


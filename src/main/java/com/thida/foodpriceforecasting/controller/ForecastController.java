package com.thida.foodpriceforecasting.controller;

import com.thida.foodpriceforecasting.dto.SavedForecastResponse;
import com.thida.foodpriceforecasting.service.ForecastReadService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/forecasts")
@RequiredArgsConstructor
public class ForecastController {

    private final ForecastReadService forecastReadService;

    @GetMapping("/latest")
    public SavedForecastResponse latest(
            @RequestParam("regionId") Long regionId,
            @RequestParam("foodId") Long foodId,
            @RequestParam("unit") String unit) {

        return forecastReadService.latest(regionId, foodId, unit);
    }
}

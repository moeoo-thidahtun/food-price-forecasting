package com.thida.foodpriceforecasting.dto;

public record ForecastPreparationSelection(
        Long regionId,
        Long foodId,
        String unit) {
}

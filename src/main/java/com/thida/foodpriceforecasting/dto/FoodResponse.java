package com.thida.foodpriceforecasting.dto;

public record FoodResponse(
        Long foodId,
        String foodName,
        String foodCategory) {
}

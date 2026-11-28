package com.thida.foodpriceforecasting.dto;

public record ForecastModelInformation(
        ForecastModelDetails foodPrice,
        ForecastModelDetails rainfall,
        ForecastModelDetails conflict,
        ForecastModelDetails exchangeRate
) {
}

package com.thida.foodpriceforecasting.dto;

/*
Parameters are textual metadata. For example, order can contain "(1,1,1)".
 */

import java.util.Map;
public record ForecastModelDetails(
        String modelName,
        Map<String, String> parameters
) {
    public ForecastModelDetails {
        parameters = Map.copyOf(parameters);
    }
}

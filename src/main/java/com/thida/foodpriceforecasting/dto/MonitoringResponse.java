package com.thida.foodpriceforecasting.dto;

import java.math.BigDecimal;

public record MonitoringResponse(
        String month,
        BigDecimal representativePrice,
        String unit,
        BigDecimal percentageChange,
        boolean spike) {
}

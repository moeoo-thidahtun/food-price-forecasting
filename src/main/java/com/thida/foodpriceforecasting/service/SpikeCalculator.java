package com.thida.foodpriceforecasting.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

@Service
public class SpikeCalculator {
    private final BigDecimal threshold;

    public SpikeCalculator(@Value("${monitoring.spike-threshold-percent}") BigDecimal threshold) {
        if (threshold.signum() <= 0) throw new IllegalArgumentException("Spike threshold must be positive");
        this.threshold = threshold;
    }

    public BigDecimal change(LocalDate month, BigDecimal price, LocalDate previousMonth, BigDecimal previousPrice) {
        if (previousMonth == null || !previousMonth.plusMonths(1).equals(month)
                || previousPrice == null || previousPrice.signum() == 0) return null;
        return price.subtract(previousPrice).multiply(BigDecimal.valueOf(100))
                .divide(previousPrice, 6, RoundingMode.HALF_UP);
    }

    public boolean isSpike(BigDecimal percentageChange) {
        return percentageChange != null && percentageChange.compareTo(threshold) >= 0;
    }
}


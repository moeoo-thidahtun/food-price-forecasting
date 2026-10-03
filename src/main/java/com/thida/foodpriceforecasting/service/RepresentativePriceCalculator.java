package com.thida.foodpriceforecasting.service;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
public class RepresentativePriceCalculator {
    /**
     * Temporary demo choice: unweighted arithmetic mean of market observations.
     * This is not a finalized research/design rule. Change this strategy independently
     * of CSV ingestion, monthly grouping, spike detection and the API.
     */
    public BigDecimal calculate(List<BigDecimal> prices) {
        if (prices.isEmpty()) throw new IllegalArgumentException("Cannot aggregate an empty series");
        return prices.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(prices.size()), 6, RoundingMode.HALF_UP);
    }
}


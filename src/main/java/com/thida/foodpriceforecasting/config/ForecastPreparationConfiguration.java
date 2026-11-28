package com.thida.foodpriceforecasting.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
public class ForecastPreparationConfiguration {
    @Bean("forecastPreparationClock")
    public Clock forecastPreparationClock() {
        return Clock.system(ZoneId.of("America/Los_Angeles"));
    }
}

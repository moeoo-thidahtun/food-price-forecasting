package com.thida.foodpriceforecasting.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableScheduling
@ConditionalOnProperty(
        prefix = "forecast",
        name = "scheduler-enabled",
        havingValue = "true"
)
public class ForecastSchedulerConfiguration {
    public static final String EXECUTOR_NAME = "forecastExecutor";

    @Bean(name = EXECUTOR_NAME)
    public ThreadPoolTaskExecutor forecastExecutor(
            ForecastProperties properties
    ) {
        properties.validateScheduling();

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setThreadNamePrefix("forecast-worker-");

        return executor;
    }
}

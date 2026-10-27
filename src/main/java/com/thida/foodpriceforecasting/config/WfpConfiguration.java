package com.thida.foodpriceforecasting.config;

import com.thida.foodpriceforecasting.client.HdxClient;
import com.thida.foodpriceforecasting.client.HttpHdxClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;

@Configuration
@EnableConfigurationProperties(WfpProperties.class)
public class WfpConfiguration {
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(
            prefix = "wfp",
            name = "enabled",
            havingValue = "true"
    )
    public static class ScheduledHdxConfiguration {

        @Bean
        public HdxClient hdxClient(WfpProperties properties) {
            validate(properties);
            return new HttpHdxClient(properties);
        }

        private void validate(WfpProperties properties) {
            requireText(properties.getDatasetId(), "wfp.dataset-id");

            String marketsId =
                    properties.getResources().getMarketsId();

            String pricesId =
                    properties.getResources().getFoodPricesId();

            requireText(marketsId, "wfp.resources.markets-id");
            requireText(pricesId, "wfp.resources.food-prices-id");

            if (marketsId.equals(pricesId)) {
                throw new IllegalArgumentException(
                        "Markets and Food Prices resource IDs must be different");
            }

            var baseUrl = properties.getHdx().getApiBaseUrl();

            if (baseUrl == null
                    || !baseUrl.isAbsolute()
                    || baseUrl.getHost() == null
                    || !("https".equalsIgnoreCase(baseUrl.getScheme())
                    || "http".equalsIgnoreCase(baseUrl.getScheme()))
                    || !baseUrl.getPath().endsWith("/")) {
                throw new IllegalArgumentException(
                        "wfp.hdx.api-base-url must be an HTTP(S) URL ending with /");
            }

            requirePositive(
                    properties.getHttp().getConnectTimeout(),
                    "wfp.http.connect-timeout");

            requirePositive(
                    properties.getHttp().getRequestTimeout(),
                    "wfp.http.request-timeout");

            requirePositive(
                    properties.getScheduler().getFixedDelay(),
                    "wfp.scheduler.fixed-delay");

            requireNonNegative(
                    properties.getScheduler().getInitialDelay(),
                    "wfp.scheduler.initial-delay");

            requireNonNegative(
                    properties.getHttp().getRetryBackoff(),
                    "wfp.http.retry-backoff");

            if (properties.getHttp().getMaxRetries() < 0) {
                throw new IllegalArgumentException(
                        "wfp.http.max-retries cannot be negative");
            }

            if (properties.getDownload().getMaxBytes() <= 0) {
                throw new IllegalArgumentException(
                        "wfp.download.max-bytes must be positive");
            }

            if (properties.getStorage().getDirectory() == null) {
                throw new IllegalArgumentException(
                        "wfp.storage.directory is required");
            }
        }

        private void requireText(String value, String property) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(
                        property + " is required");
            }
        }

        private void requirePositive(Duration value, String property) {
            if (value == null || value.isZero() || value.isNegative()) {
                throw new IllegalArgumentException(
                        property + " must be positive");
            }
        }

        private void requireNonNegative(
                Duration value,
                String property
        ) {
            if (value == null || value.isNegative()) {
                throw new IllegalArgumentException(
                        property + " cannot be negative");
            }
        }
    }
}

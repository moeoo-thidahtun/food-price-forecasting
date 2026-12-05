package com.thida.foodpriceforecasting.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "forecast")
@Getter
@Setter
public class ForecastProperties {

    private URI baseUrl;
    private Duration connectTimeout;
    private Duration responseTimeout;
    private Duration retryDelay;
    private String modelRevision;

    private Boolean schedulerEnabled;
    private Duration scanInterval;
    private Duration retryCheckInterval;

    public void validate() {
        if (baseUrl == null
                || !baseUrl.isAbsolute()
                || baseUrl.getHost() == null
                || !("http".equalsIgnoreCase(baseUrl.getScheme())
                || "https".equalsIgnoreCase(baseUrl.getScheme()))
                || baseUrl.getUserInfo() != null
                || baseUrl.getQuery() != null
                || baseUrl.getFragment() != null) {
            throw new IllegalArgumentException(
                    "forecast.base-url must be an absolute HTTP(S) server URL");
        }

        String path = baseUrl.getPath();

        if (path != null && !path.isEmpty() && !"/".equals(path)) {
            throw new IllegalArgumentException(
                    "forecast.base-url must identify the server root");
        }

        requirePositive(connectTimeout, "forecast.connect-timeout");
        requirePositive(responseTimeout, "forecast.response-timeout");
        requirePositive(retryDelay, "forecast.retry-delay");

        if (modelRevision == null
                || modelRevision.isBlank()
                || modelRevision.length() > 80) {
            throw new IllegalArgumentException(
                    "forecast.model-revision must contain 1–80 characters");
        }
    }

    public void validateScheduling() {
        if (schedulerEnabled == null) {
            throw new IllegalArgumentException(
                    "forecast.scheduler-enabled must be configured");
        }

        requirePositive(scanInterval, "forecast.scan-interval");
        requirePositive(
                retryCheckInterval,
                "forecast.retry-check-interval");
    }

    private static void requirePositive(
            Duration value,
            String property
    ) {
        if (value == null
                || value.isNegative()
                || value.isZero()
                || value.toMillis() < 1) {
            throw new IllegalArgumentException(
                    property + " must be at least one millisecond");
        }
    }
}

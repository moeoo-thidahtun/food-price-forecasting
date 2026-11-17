package com.thida.foodpriceforecasting.config;

import com.thida.foodpriceforecasting.client.HttpHdxClient;
import com.thida.foodpriceforecasting.external.ExternalHdx;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ExternalSourceProperties.class)
public class ExternalCollectionConfiguration {
    @Bean
    public ExternalHdx externalHdx(ExternalSourceProperties properties) {
        validate(properties);

        var hdx = properties.getHdx();
        var settings = new WfpProperties();
        settings.getHdx().setApiBaseUrl(hdx.getApiBaseUrl());
        settings.getHttp().setConnectTimeout(hdx.getConnectTimeout());
        settings.getHttp().setRequestTimeout(hdx.getRequestTimeout());
        settings.getHttp().setMaxRetries(hdx.getMaxRetries());
        settings.getHttp().setRetryBackoff(hdx.getRetryBackoff());
        settings.getDownload().setMaxBytes(properties.getStorage().getMaxBytes());

        return new ExternalHdx(new HttpHdxClient(settings));
    }

    private static void validate(ExternalSourceProperties properties) {
        validateHdxSource(properties.getAcled(), "external.acled");
        validateHdxSource(properties.getChirps(), "external.chirps");

        if (properties.getRtfx().isEnabled()) {
            requireText(properties.getRtfx().getDatasetId(), "external.rtfx.dataset-id");
        }

        var hdx = properties.getHdx();
        URI baseUrl = hdx.getApiBaseUrl();
        if (baseUrl == null || !"https".equalsIgnoreCase(baseUrl.getScheme())
                || baseUrl.getHost() == null || baseUrl.getPath() == null
                || !baseUrl.getPath().endsWith("/") || baseUrl.getUserInfo() != null
                || baseUrl.getQuery() != null || baseUrl.getFragment() != null) {
            throw new IllegalArgumentException(
                    "external.hdx.api-base-url must be an HTTPS base URL ending with /");
        }

        requirePositive(hdx.getConnectTimeout(), "external.hdx.connect-timeout");
        requirePositive(hdx.getRequestTimeout(), "external.hdx.request-timeout");
        requireNonNegative(hdx.getRetryBackoff(), "external.hdx.retry-backoff");
        if (hdx.getMaxRetries() < 0) {
            throw new IllegalArgumentException("external.hdx.max-retries cannot be negative");
        }

        if (properties.getAcled().isEnabled() || properties.getChirps().isEnabled()
                || properties.getRtfx().isEnabled()) {
            requireNonNegative(properties.getScheduler().getInitialDelay(),
                    "external.scheduler.initial-delay");
            requirePositive(properties.getScheduler().getFixedDelay(),
                    "external.scheduler.fixed-delay");
        }
    }

    private static void validateHdxSource(
            ExternalSourceProperties.HdxSource source, String prefix
    ) {
        if (source.isEnabled()) {
            requireText(source.getDatasetId(), prefix + ".dataset-id");
            requireText(source.getResourceId(), prefix + ".resource-id");
        }
    }

    private static void requireText(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(property + " is required");
        }
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
    }

    private static void requireNonNegative(Duration value, String property) {
        if (value == null || value.isNegative()) {
            throw new IllegalArgumentException(property + " must be zero or positive");
        }
    }
}

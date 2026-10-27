package com.thida.foodpriceforecasting.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "wfp")
public class WfpProperties {
    private boolean enabled;
    private String datasetId;

    private Hdx hdx = new Hdx();
    private Resources resources = new Resources();
    private Scheduler scheduler = new Scheduler();
    private Storage storage = new Storage();
    private Http http = new Http();
    private Download download = new Download();

    @Getter
    @Setter
    public static class Hdx {
        private URI apiBaseUrl;
    }

    @Getter
    @Setter
    public static class Resources {
        private String marketsId;
        private String foodPricesId;
        private String marketsExpectedName;
        private String foodPricesExpectedName;
    }

    @Getter
    @Setter
    public static class Scheduler {
        private Duration fixedDelay;
        private Duration initialDelay;
    }

    @Getter
    @Setter
    public static class Storage {
        private String type;
        private Path directory;
    }

    @Getter
    @Setter
    public static class Http {
        private Duration connectTimeout;
        private Duration requestTimeout;
        private int maxRetries;
        private Duration retryBackoff;
    }

    @Getter
    @Setter
    public static class Download {
        private long maxBytes;
    }
}

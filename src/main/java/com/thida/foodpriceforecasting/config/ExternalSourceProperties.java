package com.thida.foodpriceforecasting.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "external")
public class ExternalSourceProperties {
    private HdxSource acled = new HdxSource();
    private HdxSource chirps = new HdxSource();
    private WorldBankSource rtfx = new WorldBankSource();
    private Hdx hdx = new Hdx();
    private Scheduler scheduler = new Scheduler();
    private Storage storage = new Storage();

    @Getter
    @Setter
    public static class HdxSource {
        private boolean enabled;
        private String datasetId;
        private String resourceId;
    }

    @Getter
    @Setter
    public static class WorldBankSource {
        private boolean enabled;
        private String datasetId;
    }

    @Getter
    @Setter
    public static class Hdx {
        private URI apiBaseUrl = URI.create("https://data.humdata.org/api/3/action/");
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration requestTimeout = Duration.ofMinutes(2);
        private int maxRetries = 3;
        private Duration retryBackoff = Duration.ofSeconds(5);
    }

    @Getter
    @Setter
    public static class Scheduler {
        private Duration initialDelay = Duration.ofMinutes(1);
        private Duration fixedDelay = Duration.ofHours(24);
    }

    @Getter
    @Setter
    public static class Storage {
        private Path directory = Path.of("./data/external");
        private long maxBytes = 104_857_600;
    }
}

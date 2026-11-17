package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Component
public class ExternalCollectionScheduler {
    private final List<ExternalSource> sources;
    private final ExternalCollectionRunner runner;
    private final ExternalSourceProperties properties;
    private ThreadPoolTaskScheduler scheduler;

    ExternalCollectionScheduler(
            List<ExternalSource> sources,
            ExternalCollectionRunner runner,
            ExternalSourceProperties properties
    ) {
        this.sources = sources;
        this.runner = runner;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        var enabledSources = sources.stream()
                .filter(source -> isEnabled(source.id()))
                .toList();
        if (enabledSources.isEmpty()) {
            return;
        }

        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        scheduler.setThreadNamePrefix("external-collection-");
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();

        var timing = properties.getScheduler();
        Instant firstRun = Instant.now().plus(timing.getInitialDelay());
        for (var source : enabledSources) {
            scheduler.scheduleWithFixedDelay(
                    () -> runner.collect(source), firstRun, timing.getFixedDelay());
        }
    }

    @PreDestroy
    void stop() {
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }

    private boolean isEnabled(ExternalSource.Id source) {
        return switch (source) {
            case ACLED -> properties.getAcled().isEnabled();
            case CHIRPS -> properties.getChirps().isEnabled();
            case RTFX -> properties.getRtfx().isEnabled();
        };
    }
}

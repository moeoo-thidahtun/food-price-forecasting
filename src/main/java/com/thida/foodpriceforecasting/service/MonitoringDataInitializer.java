package com.thida.foodpriceforecasting.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class MonitoringDataInitializer implements ApplicationRunner {
    private final CsvImportService importer;
    private final MonitoringAggregationService aggregation;
    @Value("${monitoring.import.enabled:false}") private boolean enabled;
    @Value("${monitoring.import.markets-path:}") private String marketsPath;
    @Value("${monitoring.import.prices-path:}") private String pricesPath;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (enabled) {
            if (marketsPath.isBlank() || pricesPath.isBlank())
                throw new IllegalArgumentException("Both monitoring CSV paths are required when import is enabled");
            importer.importFiles(Path.of(marketsPath), Path.of(pricesPath));
        }
        aggregation.rebuild();
    }
}

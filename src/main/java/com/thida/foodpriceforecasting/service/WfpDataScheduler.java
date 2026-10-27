package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.WfpCollectionStatus;
import com.thida.foodpriceforecasting.dto.WfpCollectionResult;
import com.thida.foodpriceforecasting.dto.WfpPipelineResult;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "wfp",
        name = "enabled",
        havingValue = "true"
)
public class WfpDataScheduler {
    private static final Logger log =
            LoggerFactory.getLogger(WfpDataScheduler.class);

    private final WfpDataCollectionService collectionService;
    private final WfpImportPipelineService pipelineService;

    @Scheduled(
            fixedDelayString = "${wfp.scheduler.fixed-delay:24h}",
            initialDelayString = "${wfp.scheduler.initial-delay:1m}"
    )
    public void runScheduledPipeline() {
        WfpCollectionResult collection;

        try {
            collection =
                    collectionService.collectChangedResources();

        } catch (Exception exception) {
            log.error(
                    "Scheduled WFP collection failed; existing data retained",
                    exception);
            return;
        }

        if (collection.failed()) {
            log.warn(
                    "WFP run {} stopped: {}",
                    collection.runId(),
                    collection.message());

            try {
                pipelineService.recordCollectionFailure(collection);

            } catch (Exception historyFailure) {
                log.error(
                        "Unable to record collection failure for WFP run {}",
                        collection.runId(),
                        historyFailure);
            }

            return;
        }

        boolean hasChanges = collection.resources().stream()
                .anyMatch(resource ->
                        resource.status()
                                == WfpCollectionStatus.READY);

        if (!hasChanges) {
            log.info(
                    "WFP run {}: no changed resources; existing data retained",
                    collection.runId());
            return;
        }

        try {
            WfpPipelineResult result =
                    pipelineService.importAndRebuild(collection);

            log.info(
                    "WFP run {} completed: {} resources, "
                            + "{} new observations, {} updated observations, "
                            + "{} monthly records",
                    result.runId(),
                    result.importedResources(),
                    result.newObservations(),
                    result.updatedObservations(),
                    result.monthlyRecords());

        } catch (Exception exception) {
            log.error(
                    "WFP run {} rolled back; existing data retained",
                    collection.runId(),
                    exception);

            try {
                pipelineService.recordProcessingFailure(
                        collection,
                        exception);

            } catch (Exception historyFailure) {
                log.error(
                        "Unable to record failure history for WFP run {}",
                        collection.runId(),
                        historyFailure);
            }
        }
    }
}

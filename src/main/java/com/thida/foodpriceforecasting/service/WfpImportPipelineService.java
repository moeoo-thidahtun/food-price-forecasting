package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.WfpCollectionStatus;
import com.thida.foodpriceforecasting.common.WfpImportStatus;
import com.thida.foodpriceforecasting.common.WfpResourceType;
import com.thida.foodpriceforecasting.config.WfpProperties;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.entity.WfpImportHistory;
import com.thida.foodpriceforecasting.repository.WfpImportHistoryRepository;
import com.thida.foodpriceforecasting.storage.RawDatasetStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "wfp",
        name = "enabled",
        havingValue = "true"
)
public class WfpImportPipelineService {
    private final CsvImportService importer;
    private final MonitoringAggregationService aggregation;
    private final RawDatasetStorage storage;
    private final WfpImportHistoryRepository history;
    private final WfpProperties properties;

    @Transactional(rollbackFor = IOException.class)
    public WfpPipelineResult importAndRebuild(
            WfpCollectionResult collection
    ) throws IOException {

        if (collection.failed()) {
            throw new IllegalArgumentException(
                    "Cannot process an incomplete WFP collection");
        }

        Map<WfpResourceType, WfpResourceCollectionResult> changed =
                new EnumMap<>(WfpResourceType.class);

        for (WfpResourceCollectionResult resource :
                collection.resources()) {

            if (resource.status() == WfpCollectionStatus.READY) {
                if (resource.resource() == null
                        || resource.storedFile() == null) {
                    throw new IllegalArgumentException(
                            "Ready resource is missing metadata or archive");
                }

                if (changed.put(resource.resourceType(), resource)
                        != null) {
                    throw new IllegalArgumentException(
                            "Duplicate collected resource type");
                }
            }
        }

        if (changed.isEmpty()) {
            return new WfpPipelineResult(
                    collection.runId(), 0, 0, 0, 0);
        }

        requireCounterpart(
                collection.datasetId(),
                changed,
                WfpResourceType.MARKETS);

        requireCounterpart(
                collection.datasetId(),
                changed,
                WfpResourceType.FOOD_PRICES);

        WfpResourceCollectionResult markets =
                changed.get(WfpResourceType.MARKETS);

        WfpResourceCollectionResult prices =
                changed.get(WfpResourceType.FOOD_PRICES);

        WfpCsvImportResult importResult =
                new WfpCsvImportResult(0, 0);

        if (markets != null && prices != null) {
            Path marketPath =
                    storage.resolveForImport(markets.storedFile());

            Path pricePath =
                    storage.resolveForImport(prices.storedFile());

            importResult = importer.importFilesWithResult(
                    marketPath,
                    pricePath);

        } else if (markets != null) {
            importer.importMarkets(
                    storage.resolveForImport(markets.storedFile()));

        } else {
            importResult = importer.importPricesWithResult(
                    storage.resolveForImport(prices.storedFile()));
        }

        // Rebuild after successful import, regardless of insert/update counts.
        int monthlyRecords = aggregation.rebuild();

        Instant completedAt = Instant.now();

        for (WfpResourceCollectionResult resource :
                changed.values()) {

            WfpImportHistory entry =
                    createEntry(collection, resource);

            entry.setStatus(WfpImportStatus.SUCCESS);
            entry.setHash(normalizeHash(resource.resource().hash()));
            entry.setLastModified(resource.resource().lastModified());
            entry.setImportedAt(completedAt);

            if (resource.resourceType()
                    == WfpResourceType.FOOD_PRICES) {
                entry.setNewObservationCount(
                        importResult.newObservations());

                entry.setUpdatedObservationCount(
                        importResult.updatedObservations());
            }

            history.save(entry);
        }

        return new WfpPipelineResult(
                collection.runId(),
                changed.size(),
                importResult.newObservations(),
                importResult.updatedObservations(),
                monthlyRecords);
    }

    private void requireCounterpart(
            String datasetId,
            Map<WfpResourceType, WfpResourceCollectionResult> changed,
            WfpResourceType type
    ) {

        if (changed.containsKey(type)) {
            return;
        }

        boolean importedPreviously = history
                .findFirstByDatasetIdAndResourceTypeAndStatusOrderByImportedAtDescIdDesc(
                        datasetId,
                        type,
                        WfpImportStatus.SUCCESS)
                .isPresent();

        if (!importedPreviously) {
            throw new IllegalStateException(
                    "Initial WFP processing requires both Markets and Food Prices");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordProcessingFailure(
            WfpCollectionResult collection,
            Exception failure
    ) {

        String error = limitMessage(failureMessage(failure));

        for (WfpResourceCollectionResult resource :
                collection.resources()) {

            if (resource.status() != WfpCollectionStatus.READY) {
                continue;
            }

            saveFailure(collection, resource, error);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordCollectionFailure(
            WfpCollectionResult collection
    ) {

        for (WfpResourceCollectionResult resource :
                collection.resources()) {

            if (resource.status() == WfpCollectionStatus.UNCHANGED) {
                continue;
            }

            String message =
                    resource.status() == WfpCollectionStatus.READY
                            ? "CSV archived, but import postponed because "
                            + "another resource could not be collected"
                            : resource.message();

            saveFailure(
                    collection,
                    resource,
                    limitMessage(message));
        }
    }

    private void saveFailure(
            WfpCollectionResult collection,
            WfpResourceCollectionResult resource,
            String error
    ) {

        WfpImportHistory entry =
                createEntry(collection, resource);

        entry.setStatus(WfpImportStatus.FAILED);
        entry.setErrorMessage(error);

        // hash, lastModified, and importedAt remain null.
        // Freshness queries use SUCCESS records only.
        history.save(entry);
    }

    private WfpImportHistory createEntry(
            WfpCollectionResult collection,
            WfpResourceCollectionResult resource
    ) {

        WfpImportHistory entry = new WfpImportHistory();

        entry.setRunId(collection.runId());
        entry.setDatasetId(collection.datasetId());
        entry.setResourceType(resource.resourceType());
        entry.setAttemptedAt(Instant.now());

        entry.setResourceId(
                resource.resource() == null
                        ? configuredResourceId(resource.resourceType())
                        : resource.resource().id());

        if (resource.storedFile() != null) {
            entry.setStorageLocation(
                    resource.storedFile().storageLocation());

            entry.setSha256Checksum(
                    resource.storedFile().sha256Checksum());
        }

        return entry;
    }

    private String configuredResourceId(WfpResourceType type) {
        return switch (type) {
            case MARKETS ->
                    properties.getResources().getMarketsId();
            case FOOD_PRICES ->
                    properties.getResources().getFoodPricesId();
        };
    }

    private String normalizeHash(String hash) {
        return hash == null || hash.isBlank()
                ? null
                : hash.trim();
    }

    private String failureMessage(Exception failure) {
        String message = failure.getMessage();

        return message == null || message.isBlank()
                ? failure.getClass().getSimpleName()
                : message;
    }

    private String limitMessage(String message) {
        if (message == null || message.isBlank()) {
            return "WFP attempt failed";
        }

        return message.length() > 2000
                ? message.substring(0, 2000)
                : message;
    }
}

package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.client.HdxClient;
import com.thida.foodpriceforecasting.common.WfpCollectionStatus;
import com.thida.foodpriceforecasting.common.WfpImportStatus;
import com.thida.foodpriceforecasting.common.WfpResourceType;
import com.thida.foodpriceforecasting.config.WfpProperties;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.entity.WfpImportHistory;
import com.thida.foodpriceforecasting.repository.WfpImportHistoryRepository;
import com.thida.foodpriceforecasting.storage.RawDatasetStorage;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.*;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "wfp",
        name = "enabled",
        havingValue = "true"
)
public class WfpDataCollectionService {
    private static final Logger log =
            LoggerFactory.getLogger(WfpDataCollectionService.class);

    private final WfpProperties properties;
    private final HdxClient hdxClient;
    private final RawDatasetStorage storage;
    private final WfpImportHistoryRepository history;

    public WfpCollectionResult collectChangedResources() {
        UUID runId = UUID.randomUUID();
        String datasetId = properties.getDatasetId();

        Map<WfpResourceType, HdxResource> selected;

        try {
            HdxDataset dataset =
                    hdxClient.fetchDataset(datasetId);

            selected = new EnumMap<>(WfpResourceType.class);

            selected.put(
                    WfpResourceType.MARKETS,
                    findResource(
                            dataset,
                            properties.getResources().getMarketsId(),
                            properties.getResources()
                                    .getMarketsExpectedName()));

            selected.put(
                    WfpResourceType.FOOD_PRICES,
                    findResource(
                            dataset,
                            properties.getResources().getFoodPricesId(),
                            properties.getResources()
                                    .getFoodPricesExpectedName()));

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            log.warn("WFP collection {} interrupted", runId);

            return metadataFailure(
                    runId,
                    datasetId,
                    "HDX metadata request was interrupted");

        } catch (Exception exception) {
            log.error(
                    "WFP collection {} failed during metadata discovery",
                    runId,
                    exception);

            return metadataFailure(
                    runId,
                    datasetId,
                    "HDX metadata discovery failed: "
                            + failureMessage(exception));
        }

        List<WfpResourceCollectionResult> results =
                new ArrayList<>();

        boolean failed = false;

        for (WfpResourceType type : WfpResourceType.values()) {
            HdxResource resource = selected.get(type);

            try {
                results.add(
                        collectResource(datasetId, type, resource));

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();

                log.warn(
                        "WFP collection {} interrupted for {}",
                        runId,
                        type);

                results.add(new WfpResourceCollectionResult(
                        type,
                        WfpCollectionStatus.FAILED,
                        resource,
                        null,
                        "Download was interrupted"));

                failed = true;
                break;

            } catch (Exception exception) {
                log.error(
                        "WFP collection {} failed for {}",
                        runId,
                        type,
                        exception);

                results.add(new WfpResourceCollectionResult(
                        type,
                        WfpCollectionStatus.FAILED,
                        resource,
                        null,
                        "Resource collection failed: "
                                + failureMessage(exception)));

                failed = true;
            }
        }

        return new WfpCollectionResult(
                runId,
                datasetId,
                List.copyOf(results),
                failed,
                failed
                        ? "Collection incomplete; database processing postponed"
                        : "Collection completed");
    }

    private WfpCollectionResult metadataFailure(
            UUID runId,
            String datasetId,
            String message
    ) {

        List<WfpResourceCollectionResult> failures =
                Arrays.stream(WfpResourceType.values())
                        .map(type -> new WfpResourceCollectionResult(
                                type,
                                WfpCollectionStatus.FAILED,
                                null,
                                null,
                                message))
                        .toList();

        return new WfpCollectionResult(
                runId,
                datasetId,
                failures,
                true,
                message);
    }

    private HdxResource findResource(
            HdxDataset dataset,
            String resourceId,
            String expectedName
    ) throws IOException {

        List<HdxResource> matches = dataset.resources().stream()
                .filter(Objects::nonNull)
                .filter(resource -> resourceId.equals(resource.id()))
                .toList();

        if (matches.size() != 1) {
            throw new IOException(
                    "Expected exactly one HDX resource with ID "
                            + resourceId
                            + "; found "
                            + matches.size());
        }

        HdxResource resource = matches.getFirst();

        if (resource.format() == null
                || !"CSV".equalsIgnoreCase(resource.format().trim())) {
            throw new IOException(
                    "Configured HDX resource is not CSV: " + resourceId);
        }

        if (expectedName != null
                && !expectedName.isBlank()
                && !expectedName.equals(resource.name())) {
            throw new IOException(
                    "Unexpected name for HDX resource " + resourceId);
        }

        return resource;
    }

    private WfpResourceCollectionResult collectResource(
            String datasetId,
            WfpResourceType type,
            HdxResource resource
    ) throws IOException, InterruptedException {

        WfpImportHistory previous = history
                .findFirstByDatasetIdAndResourceTypeAndStatusOrderByImportedAtDescIdDesc(
                        datasetId,
                        type,
                        WfpImportStatus.SUCCESS)
                .orElse(null);

        boolean sameResource = previous != null
                && resource.id().equals(previous.getResourceId());

        String remoteHash = normalizeHash(resource.hash());

        if (sameResource
                && remoteHash != null
                && remoteHash.equals(previous.getHash())) {

            log.info(
                    "WFP {} unchanged; resource {}",
                    type,
                    resource.id());

            return new WfpResourceCollectionResult(
                    type,
                    WfpCollectionStatus.UNCHANGED,
                    resource,
                    null,
                    "HDX hash unchanged");
        }

        if (resource.size() != null
                && resource.size() >
                properties.getDownload().getMaxBytes()) {
            throw new IOException(
                    "HDX resource size exceeds wfp.download.max-bytes");
        }

        URI downloadUrl = resolveDownloadUrl(resource);
        StoredRawFile stored;

        try (InputStream content =
                     hdxClient.openDownload(downloadUrl)) {

            stored = storage.archive(type, resource, content);
        }

        if (remoteHash == null
                && sameResource
                && stored.sha256Checksum().equals(
                previous.getSha256Checksum())) {

            log.info(
                    "WFP {} unchanged by SHA-256; archive retained at {}",
                    type,
                    stored.storageLocation());

            return new WfpResourceCollectionResult(
                    type,
                    WfpCollectionStatus.UNCHANGED,
                    resource,
                    stored,
                    "HDX hash missing; SHA-256 unchanged");
        }

        log.info(
                "WFP {} archived at {}",
                type,
                stored.storageLocation());

        return new WfpResourceCollectionResult(
                type,
                WfpCollectionStatus.READY,
                resource,
                stored,
                "Changed resource ready for import");
    }

    private URI resolveDownloadUrl(HdxResource resource)
            throws IOException {

        String value = resource.downloadUrl();

        if (value == null || value.isBlank()) {
            value = resource.url();
        }

        if (value == null || value.isBlank()) {
            throw new IOException(
                    "HDX resource has no download_url or url");
        }

        try {
            return URI.create(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new IOException(
                    "Invalid HDX resource download URL",
                    exception);
        }
    }

    private String normalizeHash(String hash) {
        return hash == null || hash.isBlank()
                ? null
                : hash.trim();
    }

    private String failureMessage(Exception exception) {
        String message = exception.getMessage();

        return message == null || message.isBlank()
                ? exception.getClass().getSimpleName()
                : message;
    }
}

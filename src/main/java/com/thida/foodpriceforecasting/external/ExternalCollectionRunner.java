package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.dto.StoredRawFile;
import com.thida.foodpriceforecasting.entity.ExternalImportHistory;
import com.thida.foodpriceforecasting.external.ExternalSource.Release;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ExternalCollectionRunner {
    private static final Logger log = LoggerFactory.getLogger(ExternalCollectionRunner.class);

    private final ExternalArchive archive;
    private final ExternalImportStore store;

    ExternalCollectionRunner(ExternalArchive archive, ExternalImportStore store) {
        this.archive = archive;
        this.store = store;
    }

    void collect(ExternalSource source) {
        UUID run = UUID.randomUUID();
        Instant started = Instant.now();
        Release release = null;
        StoredRawFile file = null;

        try {
            ExternalImportHistory previous = store.latest(source.id()).orElse(null);
            release = source.discover();
            if (skip(release, previous)) {
                log.info("External source {} is current", source.id());
                return;
            }

            try (var in = source.open(release)) {
                file = archive.save(source.id(), run, release.filename(), in);
            }

            boolean reuseImportedBytes = source.id() != ExternalSource.Id.RTFX
                    && previous != null
                    && file.sha256Checksum().equals(previous.getSha256());
            List<Object[]> rows = reuseImportedBytes ? null
                    : source.parse(Path.of(URI.create(file.storageLocation())), release);

            var result = store.commit(source.id(), run, started, release, file, rows,
                    previous == null ? null : previous.getId());

            if (result.isPresent()) {
                var counts = result.get();
                log.info("External import {} {} completed: {} observations, {} aggregates",
                        source.id(), run, counts.observations(), counts.aggregates());
            } else {
                log.info("External import {} {} deferred after a concurrent commit", source.id(), run);
            }
        } catch (Exception e) {
            log.error("External import {} {} failed", source.id(), run, e);
            try {
                store.failure(source.id(), run, started, release, file, e);
            } catch (Exception historyError) {
                log.error("Unable to record external import failure {} {}", source.id(), run, historyError);
            } finally {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    static boolean skip(Release release, ExternalImportHistory previous) {
        if (previous == null) {
            return false;
        }
        if (release.date() != null && previous.getReleaseDate() != null
                && release.date().isBefore(previous.getReleaseDate())) {
            return true;
        }
        return release.revision() != null
                && release.revision().equals(previous.getSourceRevision())
                && release.datasetId().equals(previous.getDatasetId())
                && release.resourceId().equals(previous.getResourceId())
                && release.filename().equals(previous.getFilename())
                && Objects.equals(release.date(), previous.getReleaseDate());
    }
}

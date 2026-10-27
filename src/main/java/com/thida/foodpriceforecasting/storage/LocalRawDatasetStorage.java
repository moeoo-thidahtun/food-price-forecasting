package com.thida.foodpriceforecasting.storage;

import com.thida.foodpriceforecasting.common.WfpResourceType;
import com.thida.foodpriceforecasting.config.WfpProperties;
import com.thida.foodpriceforecasting.dto.HdxResource;
import com.thida.foodpriceforecasting.dto.StoredRawFile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
@ConditionalOnProperty(
        prefix = "wfp",
        name = "enabled",
        havingValue = "true"
)
@ConditionalOnExpression("'${wfp.storage.type:local}' == 'local'")
public class LocalRawDatasetStorage implements RawDatasetStorage {
    private final Path baseDirectory;
    private final long maxBytes;

    public LocalRawDatasetStorage(WfpProperties properties) {
        this.baseDirectory = properties.getStorage().getDirectory()
                .toAbsolutePath()
                .normalize();

        this.maxBytes = properties.getDownload().getMaxBytes();
    }

    @Override
    public StoredRawFile archive(
            WfpResourceType resourceType,
            HdxResource resource,
            InputStream content
    ) throws IOException {

        Path folder = baseDirectory
                .resolve(resourceType.getStorageFolder())
                .resolve(safeResourceId(resource.id()))
                .normalize();

        if (!folder.startsWith(baseDirectory)) {
            throw new IOException(
                    "Archive directory is outside configured storage");
        }

        Files.createDirectories(folder);

        String filename = Instant.now().toEpochMilli()
                + "-"
                + UUID.randomUUID()
                + ".csv";

        Path archive = folder.resolve(filename);
        Path partial = folder.resolve(filename + ".part");

        MessageDigest digest = sha256();
        long total = 0;
        boolean completed = false;

        try {
            try (OutputStream output = Files.newOutputStream(
                    partial,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {

                byte[] buffer = new byte[8192];
                int read;

                while ((read = content.read(buffer)) != -1) {
                    if (read == 0) {
                        continue;
                    }

                    if (read > maxBytes - total) {
                        throw new IOException(
                                "Downloaded CSV exceeds wfp.download.max-bytes");
                    }

                    output.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    total += read;
                }
            }

            if (total == 0) {
                throw new IOException("Downloaded CSV is empty");
            }

            try {
                Files.move(
                        partial,
                        archive,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(partial, archive);
            }

            completed = true;

            return new StoredRawFile(
                    archive.toUri().toString(),
                    total,
                    HexFormat.of().formatHex(digest.digest()));

        } finally {
            if (!completed) {
                Files.deleteIfExists(partial);
            }
        }
    }

    @Override
    public Path resolveForImport(StoredRawFile file)
            throws IOException {

        if (file == null || file.storageLocation() == null) {
            throw new IOException("Missing archived file location");
        }

        Path path;

        try {
            URI location = URI.create(file.storageLocation());

            if (!"file".equalsIgnoreCase(location.getScheme())) {
                throw new IOException(
                        "Local storage requires a file URI");
            }

            path = Path.of(location).toAbsolutePath().normalize();

        } catch (IllegalArgumentException exception) {
            throw new IOException(
                    "Invalid archived file location",
                    exception);
        }

        if (!path.startsWith(baseDirectory)
                || !Files.isRegularFile(path)) {
            throw new IOException(
                    "Archived CSV is missing or outside configured storage");
        }

        return path;
    }

    private String safeResourceId(String resourceId)
            throws IOException {

        if (resourceId == null
                || !resourceId.matches("[A-Za-z0-9_-]+")) {
            throw new IOException(
                    "Resource ID cannot be used as an archive folder");
        }

        return resourceId;
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }
}

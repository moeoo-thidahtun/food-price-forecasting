package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import com.thida.foodpriceforecasting.dto.StoredRawFile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class ExternalArchive {
    private final Path root;
    private final long maxBytes;

    ExternalArchive(ExternalSourceProperties properties) {
        var storage = properties.getStorage();
        if (storage.getDirectory() == null) {
            throw new IllegalArgumentException("external.storage.directory is required");
        }
        if (storage.getMaxBytes() <= 0) {
            throw new IllegalArgumentException("external.storage.max-bytes must be positive");
        }

        root = storage.getDirectory().toAbsolutePath().normalize();
        maxBytes = storage.getMaxBytes();
    }

    StoredRawFile save(ExternalSource.Id source, UUID run, String filename, InputStream in)
            throws IOException {
        return saveIn(root.resolve(source.name()).resolve(run.toString()), filename, in);
    }

    StoredRawFile saveIn(Path directory, String filename, InputStream in) throws IOException {
        if (!filename.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,239}")
                || !directory.toAbsolutePath().normalize().startsWith(root)) {
            throw new IOException("Invalid external archive path");
        }

        Files.createDirectories(directory);
        Path target = directory.resolve(filename);
        Path partial = Files.createTempFile(directory, ".external-", ".part");
        MessageDigest digest = sha256();
        long size = 0;

        try {
            try (var out = Files.newOutputStream(partial)) {
                byte[] buffer = new byte[8192];
                for (int read; (read = in.read(buffer)) != -1;) {
                    if (read > maxBytes - size) {
                        throw new IOException("External archive exceeds byte limit");
                    }
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    size += read;
                }
            }

            if (size == 0) {
                throw new IOException("External archive is empty");
            }

            try {
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(partial, target);
            }

            return new StoredRawFile(
                    target.toUri().toString(), size, HexFormat.of().formatHex(digest.digest()));
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}

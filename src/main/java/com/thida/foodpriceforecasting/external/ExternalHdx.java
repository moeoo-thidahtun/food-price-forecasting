package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.client.HdxClient;
import com.thida.foodpriceforecasting.dto.HdxResource;
import com.thida.foodpriceforecasting.external.ExternalSource.Release;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;

public class ExternalHdx {
    private final HdxClient client;

    public ExternalHdx(HdxClient client) {
        this.client = client;
    }

    Release discover(String dataset, String resource, String format)
            throws IOException, InterruptedException {
        HdxResource entry = client.fetchDataset(dataset).resources().stream()
                .filter(candidate -> resource.equals(candidate.id()))
                .findFirst()
                .orElseThrow(() -> new IOException("Missing HDX resource " + resource));

        if (!format.equalsIgnoreCase(entry.format())) {
            throw new IOException("Unexpected HDX format for " + resource);
        }

        String url = text(entry.downloadUrl());
        if (url == null) {
            url = text(entry.url());
        }
        if (url == null) {
            throw new IOException("Missing HDX download URL for " + resource);
        }

        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IOException("Expected an HTTPS HDX download URL");
        }

        String path = uri.getPath();
        String filename = path.substring(path.lastIndexOf('/') + 1);
        String suffix = "." + format.toLowerCase(Locale.ROOT);
        if (!filename.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            filename = resource + suffix;
        }

        String hash = text(entry.hash());
        String modified = text(entry.lastModified());
        String revision = hash == null && modified == null ? null
                : Objects.toString(hash, "") + "|" + Objects.toString(modified, "");

        return new Release(dataset, resource, filename, null, revision, uri);
    }

    InputStream open(Release release) throws IOException, InterruptedException {
        return client.openDownload(release.download());
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

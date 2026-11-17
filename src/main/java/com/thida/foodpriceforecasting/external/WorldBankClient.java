package com.thida.foodpriceforecasting.external;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

@Component
public class WorldBankClient {
    private static final String HOST = "microdata.worldbank.org";
    private static final Pattern ARCHIVE =
            Pattern.compile("^MMR_RTFX_mkt_\\d{4}_(\\d{4}-\\d{2}-\\d{2})\\.zip$");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final RestClient metadata;
    private final ExternalSourceProperties properties;

    WorldBankClient(ExternalSourceProperties properties) {
        this.properties = properties;
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMinutes(2));
        metadata = RestClient.builder().requestFactory(factory).build();
    }

    ExternalSource.Release latest() {
        String datasetId = properties.getRtfx().getDatasetId();
        if (datasetId == null || datasetId.isBlank()) {
            throw new IllegalStateException("external.rtfx.dataset-id is required");
        }

        URI listingUri = UriComponentsBuilder.newInstance()
                .scheme("https")
                .host(HOST)
                .pathSegment("api", "downloads", datasetId, "files")
                .queryParam("type", "data")
                .build()
                .encode()
                .toUri();

        Listing listing = metadata.get().uri(listingUri).retrieve().body(Listing.class);
        return select(datasetId, listing);
    }

    static ExternalSource.Release select(String datasetId, Listing listing) {
        if (listing == null || !"success".equals(listing.status()) || listing.files() == null) {
            throw new IllegalArgumentException("Invalid World Bank file listing");
        }

        FileEntry file = listing.files().stream()
                .filter(entry -> entry.filename() != null && ARCHIVE.matcher(entry.filename()).matches())
                .peek(WorldBankClient::validateDate)
                .max(Comparator.comparing(FileEntry::dcdate)
                        .thenComparing(WorldBankClient::changedAt)
                        .thenComparingLong(FileEntry::resourceId))
                .orElseThrow(() -> new IllegalArgumentException("No compatible Myanmar RTFX ZIP"));

        if (file.links() == null || file.links().download() == null) {
            throw new IllegalArgumentException("Missing World Bank download URL");
        }
        URI uri = URI.create(file.links().download());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !HOST.equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IllegalArgumentException("Unexpected World Bank download URL");
        }

        String resourceId = Long.toString(file.resourceId());
        return new ExternalSource.Release(datasetId, resourceId, file.filename(),
                LocalDate.parse(file.dcdate()), resourceId + "|" + changedAt(file), uri);
    }

    InputStream open(ExternalSource.Release release) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(release.download())
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());

        if (response.statusCode() != 200) {
            response.body().close();
            throw new IOException("World Bank download returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    private static void validateDate(FileEntry entry) {
        var matcher = ARCHIVE.matcher(entry.filename());
        if (!matcher.matches()
                || !LocalDate.parse(matcher.group(1)).equals(LocalDate.parse(entry.dcdate()))) {
            throw new IllegalArgumentException("RTFX release date and filename disagree");
        }
    }

    private static Instant changedAt(FileEntry entry) {
        return entry.changed() == null || entry.changed().isBlank()
                ? Instant.EPOCH : OffsetDateTime.parse(entry.changed()).toInstant();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Listing(String status, List<FileEntry> files) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FileEntry(
            @JsonProperty("resource_id") long resourceId,
            String filename, String dcdate, String changed, Links links
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Links(String download) {}

}

package com.thida.foodpriceforecasting.client;

import com.thida.foodpriceforecasting.config.WfpProperties;
import com.thida.foodpriceforecasting.dto.HdxDataset;
import com.thida.foodpriceforecasting.dto.HdxPackageShowResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public class HttpHdxClient implements HdxClient{
    private static final Logger log =
            LoggerFactory.getLogger(HttpHdxClient.class);

    private final WfpProperties properties;
    private final HttpClient httpClient;
    private final RestClient metadataClient;

    public HttpHdxClient(WfpProperties properties) {
        this.properties = properties;

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(
                        properties.getHttp().getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(httpClient);

        factory.setReadTimeout(
                properties.getHttp().getRequestTimeout());

        this.metadataClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    @Override
    public HdxDataset fetchDataset(String datasetId)
            throws IOException, InterruptedException {

        URI endpoint = UriComponentsBuilder
                .fromUri(
                        properties.getHdx().getApiBaseUrl()
                                .resolve("package_show"))
                .queryParam("id", datasetId)
                .build()
                .encode()
                .toUri();

        HdxPackageShowResponse response =
                withRetries(() -> fetchMetadata(endpoint));

        if (response == null
                || !response.success()
                || response.result() == null
                || response.result().resources() == null) {
            throw new IOException(
                    "HDX returned an unsuccessful or incomplete dataset response");
        }

        return response.result();
    }

    private HdxPackageShowResponse fetchMetadata(URI endpoint)
            throws IOException {

        try {
            return metadataClient.get()
                    .uri(endpoint)
                    .header("Accept", "application/json")
                    .retrieve()
                    .body(HdxPackageShowResponse.class);

        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();

            if (isRetryableStatus(status)) {
                throw new RetryableHdxException(
                        "HDX metadata request returned HTTP " + status,
                        exception);
            }

            throw new IOException(
                    "HDX metadata request returned HTTP " + status,
                    exception);

        } catch (ResourceAccessException exception) {
            throw new RetryableHdxException(
                    "HDX metadata request could not be completed",
                    exception);

        } catch (RestClientException exception) {
            throw new IOException(
                    "Unable to read HDX metadata response",
                    exception);
        }
    }

    @Override
    public InputStream openDownload(URI downloadUrl)
            throws IOException, InterruptedException {

        validateDownloadUrl(downloadUrl);

        return withRetries(() -> downloadOnce(downloadUrl));
    }

    private InputStream downloadOnce(URI downloadUrl)
            throws IOException, InterruptedException {

        HttpRequest request = HttpRequest.newBuilder(downloadUrl)
                .timeout(properties.getHttp().getRequestTimeout())
                .header(
                        "Accept",
                        "text/csv, application/octet-stream;q=0.9, */*;q=0.8")
                .GET()
                .build();

        HttpResponse<InputStream> response;

        try {
            response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException exception) {
            throw new RetryableHdxException(
                    "HDX download request could not be completed",
                    exception);
        }

        int status = response.statusCode();

        if (status != 200) {
            try (InputStream ignored = response.body()) {
                // Close unsuccessful response bodies.
            }

            if (isRetryableStatus(status)) {
                throw new RetryableHdxException(
                        "HDX download returned HTTP " + status);
            }

            throw new IOException(
                    "HDX download returned HTTP " + status);
        }

        long contentLength = response.headers()
                .firstValueAsLong("Content-Length")
                .orElse(-1);

        if (contentLength > properties.getDownload().getMaxBytes()) {
            try (InputStream ignored = response.body()) {
                // Reject an oversized response before archiving.
            }

            throw new IOException(
                    "HDX download exceeds wfp.download.max-bytes");
        }

        return response.body();
    }

    private void validateDownloadUrl(URI url) throws IOException {
        if (url == null
                || !url.isAbsolute()
                || url.getHost() == null
                || !("https".equalsIgnoreCase(url.getScheme())
                || "http".equalsIgnoreCase(url.getScheme()))) {
            throw new IOException(
                    "HDX resource does not contain a valid HTTP(S) download URL");
        }
    }

    private boolean isRetryableStatus(int status) {
        return status == 408
                || status == 429
                || status >= 500;
    }

    private <T> T withRetries(IoSupplier<T> operation)
            throws IOException, InterruptedException {

        int maxRetries = properties.getHttp().getMaxRetries();

        for (int retry = 0; ; retry++) {
            try {
                return operation.get();

            } catch (RetryableHdxException exception) {
                if (retry >= maxRetries) {
                    throw exception;
                }

                log.warn(
                        "Transient HDX failure; retry {}/{}: {}",
                        retry + 1,
                        maxRetries,
                        exception.getMessage());

                Thread.sleep(
                        properties.getHttp().getRetryBackoff().toMillis());
            }
        }
    }

    @FunctionalInterface
    private interface IoSupplier<T> {
        T get() throws IOException, InterruptedException;
    }

    private static class RetryableHdxException extends IOException {

        RetryableHdxException(String message) {
            super(message);
        }

        RetryableHdxException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}


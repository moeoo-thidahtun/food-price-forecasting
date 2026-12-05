package com.thida.foodpriceforecasting.client;

import com.sun.net.httpserver.HttpServer;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.ForecastModelDetails;
import com.thida.foodpriceforecasting.dto.ForecastModelInformation;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastResponse;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.EOFException;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class ForecastClientTest {

    private static final String ENDPOINT =
            "http://127.0.0.1:8001/api/v1/forecasts/generate";

    private static final BigDecimal PRICE =
            new BigDecimal(
                    "1100.12345678901234567890123456789");

    private static final BigDecimal EXCHANGE =
            new BigDecimal(
                    "2000.98765432109876543210987654321");

    private final JsonMapper json = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private MockRestServiceServer server;
    private ForecastClient client;
    private ForecastPreparationRequest request;

    @BeforeEach
    void setUp() throws IOException {
        Path fixture = Path.of(
                "forecasting-service",
                "tests",
                "fixtures",
                "step2-prepared-request.json");

        request = json.readValue(
                Files.readString(fixture),
                ForecastPreparationRequest.class);

        RestClient.Builder builder = RestClient.builder();

        server = MockRestServiceServer.bindTo(builder).build();
        client = new ForecastClient(configuredProperties(), builder);
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void postsOnceAndPreservesRequestAndResponsePrecision() {
        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(httpRequest -> {
                    MockClientHttpRequest outgoing =
                            (MockClientHttpRequest) httpRequest;

                    String body = outgoing.getBodyAsString(
                            StandardCharsets.UTF_8);

                    ForecastPreparationRequest decoded =
                            json.readValue(
                                    body,
                                    ForecastPreparationRequest.class);

                    assertEquals(request, decoded);

                    JsonNode document = json.readTree(body);

                    assertTrue(document.get("preparedAt").isTextual());

                    assertEquals(
                            request.preparedAt().toString(),
                            document.get("preparedAt").asText());

                    for (int index = 0;
                         index < request.history().size();
                         index++) {
                        if (request.history().get(index).foodPrice() == null) {
                            JsonNode row = document.get("history").get(index);

                            assertTrue(row.has("foodPrice"));
                            assertTrue(row.get("foodPrice").isNull());
                        }
                    }

                    assertTrue(
                            outgoing.getHeaders().getContentType()
                                    .isCompatibleWith(
                                            MediaType.APPLICATION_JSON));
                })
                .andRespond(withSuccess(
                        successJson(),
                        MediaType.APPLICATION_JSON));

        ForecastResponse response = client.generate(request);

        assertEquals(ForecastRunStatus.SUCCESS, response.status());
        assertEquals(PRICE, response.forecasts().getFirst().foodPrice());
        assertEquals(EXCHANGE, response.forecasts().getFirst().exchangeRate());

        assertEquals(
                new BigDecimal("2.5"),
                response.forecasts().getFirst().conflictEvents());
    }

    @Test
    void acceptsStructuredForecastFailureNormally() {
        ForecastResponse failure = new ForecastResponse(
                request.requestId(),
                request.contractVersion(),
                request.regionId(),
                request.foodId(),
                request.unit(),
                request.currency(),
                request.forecastOrigin(),
                request.horizon(),
                ForecastRunStatus.FAILED,
                request.preparedAt().plusSeconds(1),
                List.of(),
                null,
                "Food-price forecasting failed. See service logs for details.");

        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        json.writeValueAsString(failure),
                        MediaType.APPLICATION_JSON));

        ForecastResponse response = client.generate(request);

        assertEquals(ForecastRunStatus.FAILED, response.status());
        assertTrue(response.forecasts().isEmpty());
        assertNull(response.models());
        assertFalse(response.errorMessage().isBlank());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 422, 500, 502, 503, 504})
    void wrapsHttpErrorsWithoutRetrying(int status) {
        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.valueOf(status)));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertEquals(status == 503, exception.isRetryable());

        RestClientResponseException cause = assertInstanceOf(
                RestClientResponseException.class,
                exception.getCause());

        assertEquals(status, cause.getStatusCode().value());
        assertTrue(exception.getMessage().contains("HTTP " + status));
    }

    private static Stream<Arguments> transportFailures() {
        return Stream.of(
                Arguments.of(
                        new ConnectException("Connection refused"), true),
                Arguments.of(
                        new NoRouteToHostException("No route to host"), true),
                Arguments.of(
                        new HttpConnectTimeoutException(
                                "Connection establishment timed out"), true),
                Arguments.of(
                        new IOException(
                                "Wrapped connection error",
                                new ConnectException("Connection refused")),
                        true),
                Arguments.of(
                        new HttpTimeoutException("Response timed out"), false),
                Arguments.of(
                        new SocketTimeoutException("Read timed out"), false),
                Arguments.of(
                        new IOException(
                                "Wrapped response timeout",
                                new HttpTimeoutException("Response timed out")),
                        false),
                Arguments.of(
                        new SocketException("Connection reset"), false),
                Arguments.of(
                        new EOFException("Unexpected end of response"), false),
                Arguments.of(
                        new UnknownHostException("Unknown hostname"), false),
                Arguments.of(
                        new IOException("Unclassified transport failure"), false)
        );
    }

    @ParameterizedTest
    @MethodSource("transportFailures")
    void classifiesTransportErrorsWithoutRetrying(
            IOException transportFailure,
            boolean retryable
    ) {
        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withException(transportFailure));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertEquals(retryable, exception.isRetryable());

        ResourceAccessException cause = assertInstanceOf(
                ResourceAccessException.class,
                exception.getCause());

        assertSame(transportFailure, cause.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "null", "[]", "{", "not-json", "NaN"
    })
    void rejectsEmptyOrMalformedResponsesAsNonretryable(String body) {
        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertFalse(exception.isRetryable());
        assertNotNull(exception.getCause());
    }

    @Test
    void rejectsUnexpectedContentTypeAsNonretryable() {
        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(successJson(), MediaType.TEXT_PLAIN));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertFalse(exception.isRetryable());

        assertInstanceOf(
                IllegalStateException.class,
                exception.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "requestId", "contractVersion", "regionId", "foodId",
            "unit", "currency", "forecastOrigin", "horizon",
            "generatedAt", "lifecycleStatus", "missingForecasts",
            "twoForecasts", "wrongMonth", "duplicateMonth",
            "zeroFoodPrice", "zeroExchangeRate", "negativeRainfall",
            "negativeConflict", "quotedPrediction", "missingModels",
            "missingModel", "blankModelName", "numericParameter",
            "successError", "missingErrorField"
    })
    void rejectsInvalidSuccessContractsAsNonretryable(String problem) {
        ObjectNode document = (ObjectNode) json.readTree(successJson());
        ArrayNode predictions = (ArrayNode) document.get("forecasts");
        ObjectNode first = (ObjectNode) predictions.get(0);

        switch (problem) {
            case "requestId" ->
                    document.put("requestId", UUID.randomUUID().toString());
            case "contractVersion" ->
                    document.put("contractVersion", "2.0");
            case "regionId" ->
                    document.put("regionId", request.regionId() + 1);
            case "foodId" ->
                    document.put("foodId", request.foodId() + 1);
            case "unit" ->
                    document.put("unit", "OTHER");
            case "currency" ->
                    document.put("currency", "USD");
            case "forecastOrigin" ->
                    document.put(
                            "forecastOrigin",
                            request.forecastOrigin()
                                    .minusMonths(1).toString());
            case "horizon" ->
                    document.put("horizon", 4);
            case "generatedAt" ->
                    document.putNull("generatedAt");
            case "lifecycleStatus" ->
                    document.put("status", "RUNNING");
            case "missingForecasts" ->
                    document.remove("forecasts");
            case "twoForecasts" ->
                    predictions.remove(2);
            case "wrongMonth" ->
                    first.put(
                            "month",
                            request.forecastOrigin().toString());
            case "duplicateMonth" ->
                    ((ObjectNode) predictions.get(1)).put(
                            "month",
                            request.forecastMonths().getFirst().toString());
            case "zeroFoodPrice" ->
                    first.put("foodPrice", 0);
            case "zeroExchangeRate" ->
                    first.put("exchangeRate", 0);
            case "negativeRainfall" ->
                    first.put("rainfallMm", -1);
            case "negativeConflict" ->
                    first.put("conflictEvents", -1);
            case "quotedPrediction" ->
                    first.put("foodPrice", "1100.25");
            case "missingModels" ->
                    document.putNull("models");
            case "missingModel" ->
                    ((ObjectNode) document.get("models")).remove("rainfall");
            case "blankModelName" ->
                    ((ObjectNode) document.path("models").path("foodPrice"))
                            .put("modelName", " ");
            case "numericParameter" ->
                    ((ObjectNode) document.path("models")
                            .path("foodPrice").path("parameters"))
                            .put("order", 1);
            case "successError" ->
                    document.put("errorMessage", "Unexpected error");
            case "missingErrorField" ->
                    document.remove("errorMessage");
            default ->
                    throw new IllegalArgumentException(problem);
        }

        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        json.writeValueAsString(document),
                        MediaType.APPLICATION_JSON));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertFalse(exception.isRetryable());
        assertNotNull(exception.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"forecasts", "models", "blankError"})
    void rejectsInvalidFailedContractsAsNonretryable(String problem) {
        ObjectNode document = (ObjectNode) json.readTree(successJson());

        document.put("status", "FAILED");
        document.put("errorMessage", "Controlled failure");

        if (!"forecasts".equals(problem)) {
            document.set("forecasts", json.createArrayNode());
        }

        if (!"models".equals(problem)) {
            document.putNull("models");
        }

        if ("blankError".equals(problem)) {
            document.put("errorMessage", " ");
        }

        server.expect(once(), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        json.writeValueAsString(document),
                        MediaType.APPLICATION_JSON));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(request));

        assertFalse(exception.isRetryable());
        assertNotNull(exception.getCause());
    }

    @Test
    void rejectsNullRequestWithoutMakingAnHttpCall() {
        assertThrows(
                IllegalArgumentException.class,
                () -> client.generate(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/relative",
            "ftp://localhost:8001",
            "http://user:password@localhost:8001",
            "http://localhost:8001/other",
            "http://localhost:8001?value=1"
    })
    void rejectsInvalidBaseUrls(String value) {
        ForecastProperties properties = configuredProperties();
        properties.setBaseUrl(URI.create(value));

        assertThrows(
                IllegalArgumentException.class,
                () -> new ForecastClient(properties));
    }

    @Test
    void rejectsNonpositiveTimeout() {
        ForecastProperties properties = configuredProperties();
        properties.setResponseTimeout(Duration.ZERO);

        assertThrows(
                IllegalArgumentException.class,
                () -> new ForecastClient(properties));
    }

    @Test
    void propertiesHaveNoHardcodedDefaults() {
        ForecastProperties properties = new ForecastProperties();

        assertNull(properties.getBaseUrl());
        assertNull(properties.getConnectTimeout());
        assertNull(properties.getResponseTimeout());
        assertNull(properties.getRetryDelay());
        assertNull(properties.getModelRevision());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "baseUrl", "connectTimeout", "responseTimeout",
            "retryDelay", "modelRevision"
    })
    void rejectsMissingConfiguration(String field) {
        ForecastProperties properties = configuredProperties();

        switch (field) {
            case "baseUrl" -> properties.setBaseUrl(null);
            case "connectTimeout" -> properties.setConnectTimeout(null);
            case "responseTimeout" -> properties.setResponseTimeout(null);
            case "retryDelay" -> properties.setRetryDelay(null);
            case "modelRevision" -> properties.setModelRevision(null);
            default -> throw new IllegalArgumentException(field);
        }

        assertThrows(
                IllegalArgumentException.class,
                () -> new ForecastClient(properties));
    }

    @Test
    void realResponseTimeoutIsNonretryableAndMakesOneRequest()
            throws IOException {
        AtomicInteger calls = new AtomicInteger();
        ExecutorService executor = Executors.newSingleThreadExecutor();

        HttpServer httpServer = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);

        httpServer.setExecutor(executor);

        httpServer.createContext(
                "/api/v1/forecasts/generate",
                exchange -> {
                    calls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();

                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        exchange.close();
                        return;
                    }

                    byte[] body = successJson().getBytes(
                            StandardCharsets.UTF_8);

                    try {
                        exchange.getResponseHeaders().set(
                                "Content-Type", "application/json");

                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    } catch (IOException ignored) {
                        // The client is expected to have timed out.
                    } finally {
                        exchange.close();
                    }
                });

        httpServer.start();

        try {
            ForecastProperties properties = localProperties(httpServer);
            properties.setResponseTimeout(Duration.ofMillis(500));

            ForecastClient realClient = new ForecastClient(properties);

            ForecastClientException exception = assertThrows(
                    ForecastClientException.class,
                    () -> realClient.generate(request));

            assertFalse(exception.isRetryable());

            assertInstanceOf(
                    ResourceAccessException.class,
                    exception.getCause());

            assertEquals(1, calls.get());
        } finally {
            httpServer.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    void realTransportDoesNotFollowRedirects() throws IOException {
        AtomicInteger originalCalls = new AtomicInteger();
        AtomicInteger redirectedCalls = new AtomicInteger();

        HttpServer httpServer = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);

        httpServer.createContext(
                "/api/v1/forecasts/generate",
                exchange -> {
                    originalCalls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    exchange.getResponseHeaders().set(
                            "Location", "/unexpected");
                    exchange.sendResponseHeaders(307, -1);
                    exchange.close();
                });

        httpServer.createContext(
                "/unexpected",
                exchange -> {
                    redirectedCalls.incrementAndGet();
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                });

        httpServer.start();

        try {
            ForecastClient realClient = new ForecastClient(
                    localProperties(httpServer));

            ForecastClientException exception = assertThrows(
                    ForecastClientException.class,
                    () -> realClient.generate(request));

            assertFalse(exception.isRetryable());
            assertTrue(exception.getMessage().contains("307"));
            assertEquals(1, originalCalls.get());
            assertEquals(0, redirectedCalls.get());
        } finally {
            httpServer.stop(0);
        }
    }

    @Test
    @EnabledIfSystemProperty(
            named = "forecast.live",
            matches = "true"
    )
    void liveFastApiAcceptsTheExistingStep2Fixture() {
        ForecastProperties properties = configuredProperties();

        properties.setBaseUrl(
                URI.create(System.getProperty(
                        "forecast.live.base-url",
                        properties.getBaseUrl().toString())));

        ForecastClient realClient = new ForecastClient(properties);
        ForecastResponse response = realClient.generate(request);

        assertEquals(
                ForecastRunStatus.SUCCESS,
                response.status(),
                response.errorMessage());

        assertEquals(request.requestId(), response.requestId());
        assertEquals(3, response.forecasts().size());
        assertNotNull(response.models());

        assertEquals(
                "ARIMAX",
                response.models().foodPrice().modelName());

        assertEquals(
                "SARIMA",
                response.models().rainfall().modelName());
    }

    private static ForecastProperties configuredProperties() {
        // Explicit test fixtures; production defaults live in application.properties.
        ForecastProperties properties = new ForecastProperties();

        properties.setBaseUrl(URI.create("http://127.0.0.1:8001"));
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setResponseTimeout(Duration.ofSeconds(180));
        properties.setRetryDelay(Duration.ofMinutes(1));
        properties.setModelRevision("test-v1");

        return properties;
    }

    private ForecastProperties localProperties(HttpServer httpServer) {
        ForecastProperties properties = configuredProperties();

        properties.setBaseUrl(
                URI.create(
                        "http://127.0.0.1:"
                                + httpServer.getAddress().getPort()));

        return properties;
    }

    private String successJson() {
        ForecastModelDetails model = new ForecastModelDetails(
                "Contract test model",
                Map.of("order", "(1,1,1)"));

        List<ForecastMonthPrediction> predictions =
                request.forecastMonths().stream()
                        .map(month -> new ForecastMonthPrediction(
                                month,
                                PRICE,
                                BigDecimal.ZERO,
                                new BigDecimal("2.5"),
                                EXCHANGE))
                        .toList();

        ForecastResponse response = new ForecastResponse(
                request.requestId(),
                request.contractVersion(),
                request.regionId(),
                request.foodId(),
                request.unit(),
                request.currency(),
                request.forecastOrigin(),
                request.horizon(),
                ForecastRunStatus.SUCCESS,
                request.preparedAt().plusSeconds(1),
                predictions,
                new ForecastModelInformation(model, model, model, model),
                null);

        return json.writeValueAsString(response);
    }
}


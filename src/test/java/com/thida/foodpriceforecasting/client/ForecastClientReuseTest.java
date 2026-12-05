package com.thida.foodpriceforecasting.client;

import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ForecastClientReuseTest {

    private final JsonMapper json = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private ForecastPreparationRequest request;
    private MockRestServiceServer server;
    private ForecastClient client;

    @BeforeEach
    void setUp() throws Exception {
        request = json.readValue(
                Files.readString(Path.of(
                        "forecasting-service", "tests", "fixtures",
                        "step2-prepared-request.json")),
                ForecastPreparationRequest.class);

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ForecastClient(properties(), builder);
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void sendsOneRequestAndAcceptsDifferentDecimalScale() {
        var bundle = bundle();
        var withBundle = request.withReusableExternalForecast(bundle);
        var response = response(withBundle, bundle);

        server.expect(once(), requestTo(
                        "http://127.0.0.1:8001/api/v1/forecasts/generate"))
                .andExpect(outgoing -> {
                    var mock = (MockClientHttpRequest) outgoing;

                    var decoded = json.readValue(
                            mock.getBodyAsString(StandardCharsets.UTF_8),
                            ForecastPreparationRequest.class);

                    assertEquals(withBundle, decoded);
                })
                .andRespond(withSuccess(
                        json.writeValueAsString(response),
                        MediaType.APPLICATION_JSON));

        var actual = client.generate(withBundle);

        assertEquals(ForecastRunStatus.SUCCESS, actual.status());
        bundle.validateResponse(actual);
    }

    @ParameterizedTest
    @ValueSource(strings = {"prediction", "metadata"})
    void mismatchIsNonretryableAndDoesNotTriggerFallback(String problem) {
        var bundle = bundle();
        var withBundle = request.withReusableExternalForecast(bundle);

        ObjectNode document = (ObjectNode) json.readTree(
                json.writeValueAsString(response(withBundle, bundle)));

        if ("prediction".equals(problem)) {
            ((ObjectNode) document.path("forecasts").get(0))
                    .put("exchangeRate", new BigDecimal("9999"));
        } else {
            ((ObjectNode) document.path("models")
                    .path("rainfall").path("parameters"))
                    .put("order", "changed");
        }

        server.expect(once(), requestTo(
                        "http://127.0.0.1:8001/api/v1/forecasts/generate"))
                .andRespond(withSuccess(
                        json.writeValueAsString(document),
                        MediaType.APPLICATION_JSON));

        ForecastClientException exception = assertThrows(
                ForecastClientException.class,
                () -> client.generate(withBundle));

        assertFalse(exception.isRetryable());
        assertNotNull(exception.getCause());
    }

    @Test
    @EnabledIfSystemProperty(
            named = "forecast.reuse.live",
            matches = "true")
    void liveFastApiGeneratesThenReusesExternalForecasts() {
        var properties = properties();
        properties.setBaseUrl(URI.create(System.getProperty(
                "forecast.live.base-url",
                properties.getBaseUrl().toString())));

        var realClient = new ForecastClient(properties);

        ForecastResponse first = realClient.generate(request);

        assertEquals(
                ForecastRunStatus.SUCCESS,
                first.status(),
                first.errorMessage());

        var bundle = ReusableExternalForecast.fromResponse(first);

        var secondRequest = new ForecastPreparationRequest(
                UUID.randomUUID(),
                request.contractVersion(),
                request.regionId(),
                request.foodId() + 1,
                request.unit(),
                request.currency(),
                request.preparedAt(),
                request.forecastOrigin(),
                request.horizon(),
                request.forecastMonths(),
                request.history(),
                request.diagnostics(),
                bundle);

        ForecastResponse second = realClient.generate(secondRequest);

        assertEquals(
                ForecastRunStatus.SUCCESS,
                second.status(),
                second.errorMessage());

        bundle.validateResponse(second);
        assertEquals(secondRequest.foodId(), second.foodId());
    }

    private ReusableExternalForecast bundle() {
        var model = new ForecastModelDetails(
                "Contract test model",
                Map.of(
                        "order", "(1,0,1)",
                        "warnings", "Original model warning"));

        return new ReusableExternalForecast(
                request.forecastMonths().stream()
                        .map(month -> new ExternalFactorPrediction(
                                month,
                                new BigDecimal("12.1234567890123456789"),
                                new BigDecimal("2.5"),
                                new BigDecimal("2000.9876543210987654321")))
                        .toList(),
                new ExternalFactorModelInformation(model, model, model));
    }

    private ForecastResponse response(
            ForecastPreparationRequest source,
            ReusableExternalForecast bundle
    ) {
        var foodModel = new ForecastModelDetails(
                "Contract food model",
                Map.of("order", "(1,1,1)"));

        return new ForecastResponse(
                source.requestId(),
                source.contractVersion(),
                source.regionId(),
                source.foodId(),
                source.unit(),
                source.currency(),
                source.forecastOrigin(),
                source.horizon(),
                ForecastRunStatus.SUCCESS,
                source.preparedAt().plusSeconds(1),
                bundle.forecasts().stream()
                        .map(row -> new ForecastMonthPrediction(
                                row.month(),
                                new BigDecimal("1100"),
                                row.rainfallMm().setScale(
                                        row.rainfallMm().scale() + 2),
                                row.conflictEvents().setScale(
                                        row.conflictEvents().scale() + 2),
                                row.exchangeRate().setScale(
                                        row.exchangeRate().scale() + 2)))
                        .toList(),
                new ForecastModelInformation(
                        foodModel,
                        bundle.models().rainfall(),
                        bundle.models().conflict(),
                        bundle.models().exchangeRate()),
                null);
    }

    private static ForecastProperties properties() {
        // Explicit fixtures; production configuration remains in properties.
        var properties = new ForecastProperties();
        properties.setBaseUrl(URI.create("http://127.0.0.1:8001"));
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setResponseTimeout(Duration.ofSeconds(180));
        properties.setRetryDelay(Duration.ofMinutes(30));
        properties.setModelRevision("test-v1");
        return properties;
    }
}
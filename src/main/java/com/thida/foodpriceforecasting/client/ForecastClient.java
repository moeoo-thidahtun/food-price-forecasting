package com.thida.foodpriceforecasting.client;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastResponse;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Objects;

@Component
public class ForecastClient {

    private static final String ENDPOINT =
            "/api/v1/forecasts/generate";

    private final RestClient restClient;
    private final URI endpoint;

    private final JsonMapper json = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    @Autowired
    public ForecastClient(ForecastProperties properties) {
        this(properties, createBuilder(properties));
    }

    // Tests can supply Spring's mock transport.
    ForecastClient(
            ForecastProperties properties,
            RestClient.Builder builder
    ) {
        validateConfiguration(properties);
        endpoint = properties.getBaseUrl().resolve(ENDPOINT);
        restClient = builder.build();
    }

    private static RestClient.Builder createBuilder(
            ForecastProperties properties
    ) {
        validateConfiguration(properties);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(httpClient);

        factory.setReadTimeout(properties.getResponseTimeout());

        return RestClient.builder().requestFactory(factory);
    }

    private static void validateConfiguration(
            ForecastProperties properties
    ) {
        if (properties == null) {
            throw new IllegalArgumentException(
                    "Forecast properties are required");
        }

        properties.validate();
    }

    public ForecastResponse generate(
            ForecastPreparationRequest request
    ) {
        validateRequestIdentity(request);

        String requestBody;

        try {
            requestBody = json.writeValueAsString(request);
        } catch (JacksonException exception) {
            throw new ForecastClientException(
                    "Unable to serialize the prepared forecast request",
                    false,
                    exception);
        }

        ResponseEntity<String> httpResponse;

        try {
            // Exactly one POST. No retry or fallback request.
            httpResponse = restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .toEntity(String.class);

        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();

            throw new ForecastClientException(
                    "FastAPI forecasting endpoint returned HTTP " + status,
                    status == HttpStatus.SERVICE_UNAVAILABLE.value(),
                    exception);

        } catch (ResourceAccessException exception) {
            throw new ForecastClientException(
                    "FastAPI forecasting request failed at the transport layer",
                    isRetryableConnectionFailure(exception),
                    exception);

        } catch (RestClientException exception) {
            throw new ForecastClientException(
                    "FastAPI forecasting request could not be completed",
                    false,
                    exception);
        }

        try {
            require(
                    httpResponse.getStatusCode().value()
                            == HttpStatus.OK.value(),
                    "HTTP " + httpResponse.getStatusCode().value()
                            + " received; expected HTTP 200");

            MediaType contentType =
                    httpResponse.getHeaders().getContentType();

            require(
                    contentType != null
                            && contentType.isCompatibleWith(
                            MediaType.APPLICATION_JSON),
                    "response Content-Type must be application/json");

            String responseBody = httpResponse.getBody();

            require(
                    responseBody != null && !responseBody.isBlank(),
                    "response body is empty");

            JsonNode document = json.readTree(responseBody);
            validateWireShape(document);

            // Read the original text directly into BigDecimal fields.
            ForecastResponse response = json.readValue(
                    responseBody,
                    ForecastResponse.class);

            validateResponse(request, response);
            return response;

        } catch (IllegalStateException exception) {
            throw new ForecastClientException(
                    exception.getMessage(),
                    false,
                    exception);

        } catch (RuntimeException exception) {
            throw new ForecastClientException(
                    "Invalid FastAPI forecast response: "
                            + "headers, JSON or field values "
                            + "do not match the contract",
                    false,
                    exception);
        }
    }

    private static boolean isRetryableConnectionFailure(
            Throwable exception
    ) {
        boolean connectionFailure = false;

        for (Throwable cause = exception;
             cause != null;
             cause = cause.getCause()) {

            // These failures may occur after Python received the request.
            if ((cause instanceof HttpTimeoutException
                    && !(cause instanceof HttpConnectTimeoutException))
                    || cause instanceof SocketTimeoutException) {
                return false;
            }

            if (cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException
                    || cause instanceof HttpConnectTimeoutException) {
                connectionFailure = true;
            }
        }

        return connectionFailure;
    }

    private static void validateRequestIdentity(
            ForecastPreparationRequest request
    ) {
        if (request == null
                || request.requestId() == null
                || !Constants.FORECAST_CONTRACT_VERSION.equals(
                request.contractVersion())
                || request.regionId() == null
                || request.regionId() <= 0
                || request.foodId() == null
                || request.foodId() <= 0
                || request.unit() == null
                || request.unit().isBlank()
                || !Constants.ACCEPTED_CURRENCY.equals(request.currency())
                || request.preparedAt() == null
                || request.forecastOrigin() == null
                || request.forecastOrigin().getDayOfMonth() != 1
                || request.horizon() != Constants.FORECAST_HORIZON
                || request.forecastMonths().size()
                != Constants.FORECAST_HORIZON) {
            throw new IllegalArgumentException(
                    "A prepared version 1.0 forecasting request is required");
        }

        for (int index = 0;
             index < Constants.FORECAST_HORIZON;
             index++) {
            if (!request.forecastOrigin().plusMonths(index + 1L)
                    .equals(request.forecastMonths().get(index))) {
                throw new IllegalArgumentException(
                        "Request forecast months must follow forecastOrigin");
            }
        }

        if (request.reusableExternalForecast() != null) {
            request.reusableExternalForecast()
                    .validateMonths(request.forecastMonths());
        }

        // Historical preparation remains ForecastPreparationService's job.
    }

    private static void validateWireShape(JsonNode document) {
        require(
                document != null && document.isObject(),
                "response must be a JSON object");

        for (String field : new String[]{
                "requestId", "contractVersion", "regionId", "foodId",
                "unit", "currency", "forecastOrigin", "horizon",
                "status", "generatedAt", "forecasts", "models",
                "errorMessage"
        }) {
            require(document.has(field), "missing field: " + field);
        }

        for (String field : new String[]{
                "requestId", "contractVersion", "unit", "currency",
                "forecastOrigin", "status", "generatedAt"
        }) {
            require(
                    document.path(field).isTextual(),
                    field + " must be a JSON string");
        }

        for (String field : new String[]{
                "regionId", "foodId", "horizon"
        }) {
            require(
                    document.path(field).isIntegralNumber(),
                    field + " must be a JSON integer");
        }

        require(
                document.path("forecasts").isArray(),
                "forecasts must be an array");

        require(
                document.path("errorMessage").isNull()
                        || document.path("errorMessage").isTextual(),
                "errorMessage must be a string or null");

        for (JsonNode prediction : document.path("forecasts")) {
            require(
                    prediction.isObject(),
                    "each forecast must be an object");

            require(
                    prediction.path("month").isTextual(),
                    "forecast month must be a JSON string");

            for (String field : new String[]{
                    "foodPrice", "rainfallMm",
                    "conflictEvents", "exchangeRate"
            }) {
                require(
                        prediction.path(field).isNumber(),
                        field + " must be a JSON number");
            }
        }

        JsonNode models = document.path("models");

        require(
                models.isNull() || models.isObject(),
                "models must be an object or null");

        if (models.isObject()) {
            for (String name : new String[]{
                    "foodPrice", "rainfall", "conflict", "exchangeRate"
            }) {
                JsonNode model = models.path(name);

                require(
                        model.isObject(),
                        "missing model description: " + name);

                require(
                        model.path("modelName").isTextual()
                                && !model.path("modelName")
                                .asText().isBlank(),
                        name + " modelName must be nonblank");

                JsonNode parameters = model.path("parameters");

                require(
                        parameters.isObject(),
                        name + " parameters must be an object");

                for (JsonNode value : parameters) {
                    require(
                            value.isTextual(),
                            name + " parameter values must be strings");
                }
            }
        }
    }

    public static void validateResponse(
            ForecastPreparationRequest request,
            ForecastResponse response
    ) {
        require(response != null, "response is null");

        require(
                Objects.equals(request.requestId(), response.requestId()),
                "requestId does not match");

        require(
                Objects.equals(
                        request.contractVersion(),
                        response.contractVersion()),
                "contractVersion does not match");

        require(
                Objects.equals(request.regionId(), response.regionId()),
                "regionId does not match");

        require(
                Objects.equals(request.foodId(), response.foodId()),
                "foodId does not match");

        require(
                Objects.equals(request.unit(), response.unit()),
                "unit does not match");

        require(
                Objects.equals(request.currency(), response.currency()),
                "currency does not match");

        require(
                Objects.equals(
                        request.forecastOrigin(),
                        response.forecastOrigin()),
                "forecastOrigin does not match");

        require(
                request.horizon() == response.horizon(),
                "horizon does not match");

        require(
                response.generatedAt() != null,
                "generatedAt is required");

        if (response.status() == ForecastRunStatus.FAILED) {
            require(
                    response.forecasts().isEmpty(),
                    "FAILED must contain no forecasts");

            require(
                    response.models() == null,
                    "FAILED must have null models");

            require(
                    response.errorMessage() != null
                            && !response.errorMessage().isBlank(),
                    "FAILED must contain a nonblank errorMessage");

            return;
        }

        require(
                response.status() == ForecastRunStatus.SUCCESS,
                "completed status must be SUCCESS or FAILED");

        require(
                response.errorMessage() == null,
                "SUCCESS must have a null errorMessage");

        require(
                response.models() != null,
                "SUCCESS must contain model metadata");

        require(
                response.forecasts().size() == request.horizon(),
                "SUCCESS must contain exactly three forecasts");

        for (int index = 0; index < request.horizon(); index++) {
            ForecastMonthPrediction prediction =
                    response.forecasts().get(index);

            require(
                    request.forecastMonths().get(index)
                            .equals(prediction.month()),
                    "forecast months do not match the requested order");

            validateNumber(prediction.foodPrice(), true, "foodPrice");
            validateNumber(prediction.rainfallMm(), false, "rainfallMm");
            validateNumber(
                    prediction.conflictEvents(), false, "conflictEvents");
            validateNumber(prediction.exchangeRate(), true, "exchangeRate");
        }

        if (request.reusableExternalForecast() != null) {
            request.reusableExternalForecast().validateResponse(response);
        }
    }

    private static void validateNumber(
            BigDecimal value,
            boolean strictlyPositive,
            String field
    ) {
        require(
                value != null
                        && (strictlyPositive
                        ? value.signum() > 0
                        : value.signum() >= 0),
                field + (strictlyPositive
                        ? " must be strictly positive"
                        : " must be nonnegative"));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(
                    "Invalid FastAPI forecast response: " + message);
        }
    }
}


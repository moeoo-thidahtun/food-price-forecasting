package com.thida.foodpriceforecasting.controller;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastAvailabilityStatus;
import com.thida.foodpriceforecasting.config.MonitoringSecurityConfiguration;
import com.thida.foodpriceforecasting.dto.ForecastMonthPrediction;
import com.thida.foodpriceforecasting.dto.SavedForecastResponse;
import com.thida.foodpriceforecasting.exception.ResourceNotFoundException;
import com.thida.foodpriceforecasting.exception.ValidationException;
import com.thida.foodpriceforecasting.service.ForecastReadService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(
        controllers = ForecastController.class,
        properties = "forecast.scheduler-enabled=false")
@Import({
        MonitoringSecurityConfiguration.class,
        ApiExceptionHandler.class
})
class ForecastControllerTest {

    private static final String PATH = "/api/forecasts/latest";

    private static final LocalDate ORIGIN =
            LocalDate.of(2026, 10, 1);

    private static final Instant COMPLETED =
            Instant.parse("2026-11-01T10:00:00Z");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ForecastReadService service;

    @Test
    void returnsAvailableForecastWithExactDecimalValues() throws Exception {
        SavedForecastResponse expected =
                response(ForecastAvailabilityStatus.AVAILABLE);

        when(service.latest(1L, 145L, "KG")).thenReturn(expected);

        String body = mvc.perform(get(PATH)
                        .param("regionId", "1")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availabilityStatus")
                        .value("AVAILABLE"))
                .andExpect(jsonPath("$.forecastOrigin")
                        .value("2026-10-01"))
                .andExpect(jsonPath("$.completedAt")
                        .value("2026-11-01T10:00:00Z"))
                .andExpect(jsonPath("$.forecasts.length()")
                        .value(Constants.FORECAST_HORIZON))
                .andReturn()
                .getResponse()
                .getContentAsString();

        SavedForecastResponse actual =
                JsonMapper.builder().build()
                        .readValue(body, SavedForecastResponse.class);

        assertEquals(
                0,
                expected.forecasts().getFirst().foodPrice()
                        .compareTo(actual.forecasts().getFirst().foodPrice()));

        assertEquals(
                0,
                expected.forecasts().getFirst().exchangeRate()
                        .compareTo(actual.forecasts().getFirst().exchangeRate()));

        assertNull(actual.message());

        verify(service, times(1)).latest(1L, 145L, "KG");
    }

    @Test
    void retainsPredictionsForOutdatedResponse() throws Exception {
        when(service.latest(1L, 145L, "KG"))
                .thenReturn(response(ForecastAvailabilityStatus.OUTDATED));

        mvc.perform(get(PATH)
                        .param("regionId", "1")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availabilityStatus")
                        .value("OUTDATED"))
                .andExpect(jsonPath("$.latestActualMonth")
                        .value("2026-11-01"))
                .andExpect(jsonPath("$.forecastOrigin")
                        .value("2026-10-01"))
                .andExpect(jsonPath("$.forecasts.length()")
                        .value(Constants.FORECAST_HORIZON));
    }

    @Test
    void returnsUnavailableNormally() throws Exception {
        when(service.latest(1L, 145L, "KG"))
                .thenReturn(response(ForecastAvailabilityStatus.UNAVAILABLE));

        String body = mvc.perform(get(PATH)
                        .param("regionId", "1")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availabilityStatus")
                        .value("UNAVAILABLE"))
                .andExpect(jsonPath("$.forecasts").isEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        SavedForecastResponse response =
                JsonMapper.builder().build()
                        .readValue(body, SavedForecastResponse.class);

        assertNull(response.forecastOrigin());
        assertNull(response.completedAt());
        assertNotNull(response.message());
    }

    @Test
    void missingParameterReturns400() throws Exception {
        mvc.perform(get(PATH)
                        .param("regionId", "1")
                        .param("foodId", "145"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void malformedIdentifierReturns400() throws Exception {
        mvc.perform(get(PATH)
                        .param("regionId", "invalid")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void invalidSelectionUsesExisting400Handler() throws Exception {
        when(service.latest(0L, 145L, "KG"))
                .thenThrow(new ValidationException(
                        "regionId must be a positive number"));

        mvc.perform(get(PATH)
                        .param("regionId", "0")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail")
                        .value("regionId must be a positive number"));
    }

    @Test
    void unknownSelectionUsesExisting404Handler() throws Exception {
        when(service.latest(999L, 145L, "KG"))
                .thenThrow(new ResourceNotFoundException(
                        "Region not found: 999"));

        mvc.perform(get(PATH)
                        .param("regionId", "999")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isNotFound());
    }

    @Test
    void inconsistentPersistedDataReturnsGeneric500() throws Exception {
        when(service.latest(1L, 145L, "KG"))
                .thenThrow(new IllegalStateException(
                        "Internal persisted-data details"));

        mvc.perform(get(PATH)
                        .param("regionId", "1")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail")
                        .value("Unable to process the request"));
    }

    @Test
    void permitsConfiguredFrontendOrigin() throws Exception {
        when(service.latest(1L, 145L, "KG"))
                .thenReturn(response(ForecastAvailabilityStatus.AVAILABLE));

        mvc.perform(get(PATH)
                        .header(
                                HttpHeaders.ORIGIN,
                                "http://localhost:5173")
                        .param("regionId", "1")
                        .param("foodId", "145")
                        .param("unit", "KG"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        "http://localhost:5173"));
    }

    @Test
    void permitsGetCorsPreflight() throws Exception {
        mvc.perform(options(PATH)
                        .header(
                                HttpHeaders.ORIGIN,
                                "http://localhost:5173")
                        .header(
                                HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD,
                                "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        "http://localhost:5173"));
    }

    @Test
    void doesNotExposePostOperation() throws Exception {
        mvc.perform(post(PATH))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    private SavedForecastResponse response(
            ForecastAvailabilityStatus availability) {

        List<ForecastMonthPrediction> predictions = new ArrayList<>();

        if (availability != ForecastAvailabilityStatus.UNAVAILABLE) {
            for (int index = 0;
                 index < Constants.FORECAST_HORIZON;
                 index++) {

                predictions.add(new ForecastMonthPrediction(
                        ORIGIN.plusMonths(index + 1L),
                        new BigDecimal("1234.123456789012345678901"),
                        new BigDecimal("22.123456789"),
                        new BigDecimal("2.5"),
                        new BigDecimal("2100.9876543210987654321")));
            }
        }

        return new SavedForecastResponse(
                1L,
                145L,
                "KG",
                Constants.ACCEPTED_CURRENCY,
                availability == ForecastAvailabilityStatus.OUTDATED
                        ? ORIGIN.plusMonths(1) : ORIGIN,
                new BigDecimal("1200.123456"),
                availability == ForecastAvailabilityStatus.UNAVAILABLE
                        ? null : ORIGIN,
                availability == ForecastAvailabilityStatus.UNAVAILABLE
                        ? null : COMPLETED,
                availability,
                predictions,
                switch (availability) {
                    case AVAILABLE -> null;
                    case OUTDATED -> "A newer actual month is available.";
                    case UNAVAILABLE -> "No successful forecast is available.";
                });
    }
}


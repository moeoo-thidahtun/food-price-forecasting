import { getJson } from "./monitoringApi";

export const FORECAST_AVAILABILITY = Object.freeze({
    AVAILABLE: "AVAILABLE",
    OUTDATED: "OUTDATED",
    UNAVAILABLE: "UNAVAILABLE",
});

function normalizeMonth(value) {
    return value == null ? null : value.slice(0, 7);
}

export async function getLatestForecast(
    regionId,
    foodId,
    unit,
    signal,
) {
    const params = new URLSearchParams({
        regionId: String(regionId),
        foodId: String(foodId),
        unit,
    });

    const data = await getJson(
        `/forecasts/latest?${params.toString()}`,
        signal,
    );

    const validStatus = Object.values(FORECAST_AVAILABILITY)
        .includes(data?.availabilityStatus);

    if (
        !data ||
        typeof data !== "object" ||
        Array.isArray(data) ||
        !validStatus ||
        !Array.isArray(data.forecasts)
    ) {
        throw new Error(
            "The backend returned an unexpected forecast response.",
        );
    }

    if (
        String(data.regionId) !== String(regionId) ||
        String(data.foodId) !== String(foodId) ||
        data.unit !== unit
    ) {
        throw new Error(
            "The forecast response does not match the selected region, food and unit.",
        );
    }

    // Match the YYYY-MM format used by the monitoring dashboard.
    // Keep completedAt and all numerical values unchanged.
    return {
        ...data,
        latestActualMonth: normalizeMonth(data.latestActualMonth),
        forecastOrigin: normalizeMonth(data.forecastOrigin),
        forecasts: data.forecasts.map((prediction) => ({
            ...prediction,
            month: normalizeMonth(prediction.month),
        })),
    };
}

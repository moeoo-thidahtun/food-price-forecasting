import { FORECAST_AVAILABILITY } from "../services/forecastApi";
import { formatMonth } from "../utils/formatters";

export default function ForecastStatus({
                                           unit,
                                           forecastState,
                                           latestActualMonth,
                                       }) {
    const {
        forecast = null,
        loading = true,
        error = "",
    } = forecastState ?? {};

    if (loading) {
        return (
            <p className="message" role="status">
                Loading saved forecast for unit {unit}…
            </p>
        );
    }

    if (error) {
        return (
            <div className="message error-message" role="alert">
                Saved forecast for unit {unit} could not be loaded.
                {" "}{error}
                {" "}Change a selection or refresh the page to try again.
            </div>
        );
    }

    if (!forecast) {
        return null;
    }

    if (
        forecast.availabilityStatus ===
        FORECAST_AVAILABILITY.OUTDATED
    ) {
        return (
            <p className="message" role="status">
                <strong>Outdated forecast — unit {unit}.</strong>
                {" "}
                {forecast.message ||
                    "A newer actual food-price month is available."}
                {" "}
                These saved predictions are not current future forecasts.
            </p>
        );
    }

    if (
        forecast.availabilityStatus ===
        FORECAST_AVAILABILITY.UNAVAILABLE
    ) {
        return (
            <p className="message" role="status">
                <strong>Forecast unavailable — unit {unit}.</strong>
                {" "}
                {forecast.message ||
                    "No successful saved forecast is available for this selection."}
            </p>
        );
    }

    if (forecast.forecastOrigin !== latestActualMonth) {
        return (
            <p className="message" role="status">
                <strong>Forecast not displayed — unit {unit}.</strong>
                {" "}
                Its origin does not match the latest monitoring month.
                Only historical prices are shown.
            </p>
        );
    }

    return (
        <p className="message" role="status">
            <strong>Saved forecast available — unit {unit}.</strong>
            {" "}Forecast origin:{" "}
            {formatMonth(forecast.forecastOrigin)}.
        </p>
    );
}

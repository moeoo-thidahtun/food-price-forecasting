import { FORECAST_AVAILABILITY } from "../services/forecastApi";
import { formatMonth, formatNumber } from "../utils/formatters";

import "./ForecastSummary.css";

const FORECAST_HORIZON = 3;

export default function ForecastSummary({
                                            unit,
                                            forecastState,
                                            latestActualMonth,
                                        }) {
    const forecast = forecastState?.forecast;

    if (
        !forecastState ||
        forecastState.loading ||
        forecastState.error ||
        !forecast ||
        forecast.availabilityStatus !== FORECAST_AVAILABILITY.AVAILABLE ||
        forecast.unit !== unit ||
        forecast.forecastOrigin !== latestActualMonth ||
        forecast.latestActualMonth !== latestActualMonth
    ) {
        return null;
    }

    // Sort a copy without changing the stored API response.
    const predictions = [...forecast.forecasts].sort(
        (a, b) => a.month.localeCompare(b.month),
    );

    if (predictions.length !== FORECAST_HORIZON) {
        return null;
    }

    const [year, month] = latestActualMonth.split("-").map(Number);

    const hasExpectedMonths = predictions.every((prediction, index) => {
        const expectedMonth = new Date(
            Date.UTC(year, month + index, 1),
        ).toISOString().slice(0, 7);

        return prediction.month === expectedMonth;
    });

    if (!hasExpectedMonths) {
        return null;
    }

    return (
        <section
            className="card forecast-summary"
            aria-label={`Three-month forecast summary for ${unit}`}
        >
            <h2>Three-month forecast summary</h2>

            <div className="forecast-summary-actual">
                <span>
                    Latest actual price ·{" "}
                    {formatMonth(forecast.latestActualMonth)}
                </span>

                <strong>
                    {formatNumber(forecast.latestActualPrice)}
                    {" "}{forecast.currency}/{unit}
                </strong>
            </div>

            <p className="forecast-summary-origin">
                Forecast origin: {formatMonth(forecast.forecastOrigin)}
                {" · "}Unit: {unit}
            </p>

            <div className="forecast-summary-grid">
                {predictions.map((prediction) => (
                    <article
                        className="forecast-month-card"
                        key={prediction.month}
                    >
                        <h3>{formatMonth(prediction.month)}</h3>

                        <p className="forecast-price-label">
                            Forecast Price
                        </p>

                        <p className="forecast-price-value">
                            {formatNumber(prediction.foodPrice)}
                        </p>

                        <p className="forecast-price-unit">
                            {forecast.currency}/{unit}
                        </p>

                        <dl className="forecast-factors">
                            <div>
                                <dt>Rainfall</dt>
                                <dd>
                                    {formatNumber(prediction.rainfallMm)} mm
                                </dd>
                            </div>

                            <div>
                                <dt>Conflict Events</dt>
                                <dd>
                                    {formatNumber(prediction.conflictEvents)}
                                </dd>
                            </div>

                            <div>
                                <dt>Exchange Rate</dt>
                                <dd>
                                    {formatNumber(prediction.exchangeRate)}
                                    <span className="forecast-factor-unit">
                                        {forecast.currency}/USD
                                    </span>
                                </dd>
                            </div>
                        </dl>
                    </article>
                ))}
            </div>

            <p className="forecast-summary-note">
                All forecast values are model predictions, not actual
                observations.
            </p>
        </section>
    );
}

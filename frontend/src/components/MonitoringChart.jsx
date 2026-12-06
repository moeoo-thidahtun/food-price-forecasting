import {
    CartesianGrid,
    Legend,
    Line,
    LineChart,
    ReferenceArea,
    ReferenceLine,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from "recharts";

import { FORECAST_AVAILABILITY } from "../services/forecastApi";
import { formatMonth, formatNumber } from "../utils/formatters";

const FORECAST_HORIZON = 3;
const ACTUAL_COLOR = "#2563eb";
const FORECAST_COLOR = "#f59e0b";

function PriceTooltip({
                          active,
                          payload,
                          currency,
                          unit,
                      }) {
    const row = payload?.[0]?.payload;

    if (!active || !row) {
        return null;
    }

    // The connecting point belongs to the actual series.
    const isActual = row.actualPrice !== null;
    const price = isActual ? row.actualPrice : row.forecastPrice;

    return (
        <div
            style={{
                background: "#ffffff",
                border: "1px solid #cbd5e1",
                borderRadius: 6,
                padding: "10px 12px",
                color: "#1e293b",
            }}
        >
            <strong>{formatMonth(row.month)}</strong>

            <p style={{ margin: "8px 0 0" }}>
                {isActual ? "Actual Price" : "Forecast Price (predicted)"}
                {": "}
                {formatNumber(price)} {currency} / {unit}
            </p>
        </div>
    );
}

function ForecastDot({ cx, cy, payload }) {
    // Keep the connecting actual point blue.
    if (!payload || payload.actualPrice !== null) {
        return <g />;
    }

    return (
        <circle
            cx={cx}
            cy={cy}
            r={3}
            fill={FORECAST_COLOR}
            stroke={FORECAST_COLOR}
        />
    );
}

export default function MonitoringChart({
                                            data,
                                            allData,
                                            forecastStates = {},
                                        }) {
    const groups = new Map();

    // Full history identifies the actual latest month for each unit.
    for (const row of allData) {
        if (!groups.has(row.unit)) {
            groups.set(row.unit, []);
        }

        groups.get(row.unit).push(row);
    }

    return (
        <section className="card" aria-labelledby="chart-heading">
            <h2 id="chart-heading">Monthly price trend</h2>

            <p className="section-description">
                Historical actual prices are blue. Current saved forecasts
                are orange and dashed. Different units are shown separately.
                Prices are in MMK.
            </p>

            {Array.from(groups.entries()).map(([unit, history]) => {
                const sortedHistory = [...history].sort(
                    (a, b) => a.month.localeCompare(b.month),
                );

                const latestActual = sortedHistory.at(-1);
                const forecastState = forecastStates[unit];
                const forecast = forecastState?.forecast;

                const predictions = forecast
                    ? [...forecast.forecasts].sort(
                        (a, b) => a.month.localeCompare(b.month),
                    )
                    : [];

                const hasCurrentForecast =
                    !forecastState?.loading &&
                    !forecastState?.error &&
                    forecast?.availabilityStatus ===
                    FORECAST_AVAILABILITY.AVAILABLE &&
                    forecast.unit === unit &&
                    forecast.forecastOrigin === latestActual.month &&
                    forecast.latestActualMonth === latestActual.month &&
                    predictions.length === FORECAST_HORIZON &&
                    predictions.every((prediction, index) => {
                        const [year, month] = latestActual.month
                            .split("-")
                            .map(Number);

                        const expectedMonth = new Date(
                            Date.UTC(year, month + index, 1),
                        ).toISOString().slice(0, 7);

                        return (
                            prediction.month === expectedMonth &&
                            typeof prediction.foodPrice === "number" &&
                            Number.isFinite(prediction.foodPrice) &&
                            prediction.foodPrice > 0
                        );
                    });

                // Only historical points are affected by the range selector.
                const chartData = data
                    .filter((row) => row.unit === unit)
                    .map((row) => ({
                        month: row.month,
                        actualPrice: Number(row.representativePrice),
                        forecastPrice: null,
                    }))
                    .sort((a, b) => a.month.localeCompare(b.month));

                if (hasCurrentForecast) {
                    let connectingPoint = chartData.find(
                        (row) => row.month === latestActual.month,
                    );

                    // Preserve the connection even when this unit's latest
                    // actual month falls outside the selected global range.
                    if (!connectingPoint) {
                        connectingPoint = {
                            month: latestActual.month,
                            actualPrice: Number(
                                latestActual.representativePrice,
                            ),
                            forecastPrice: null,
                        };

                        chartData.push(connectingPoint);
                    }

                    connectingPoint.forecastPrice =
                        connectingPoint.actualPrice;

                    for (const prediction of predictions) {
                        chartData.push({
                            month: prediction.month,
                            actualPrice: null,
                            forecastPrice: prediction.foodPrice,
                        });
                    }
                }

                if (chartData.length === 0) {
                    return null;
                }

                const currency = hasCurrentForecast
                    ? forecast.currency
                    : "MMK";

                return (
                    <div className="chart-panel" key={unit}>
                        <h3>Unit: {unit}</h3>

                        <div
                            className="chart-container"
                            role="group"
                            aria-label={
                                `Monthly actual food prices for ${unit}` +
                                (hasCurrentForecast
                                    ? " with three months of predicted prices."
                                    : ". No current forecast is displayed.")
                            }
                        >
                            <ResponsiveContainer
                                width="100%"
                                height="100%"
                            >
                                <LineChart
                                    data={chartData}
                                    margin={{
                                        top: 20,
                                        right: 20,
                                        bottom: 12,
                                        left: 8,
                                    }}
                                >
                                    <CartesianGrid
                                        strokeDasharray="3 3"
                                        stroke="#e2e8f0"
                                    />

                                    <XAxis
                                        dataKey="month"
                                        tickFormatter={formatMonth}
                                        minTickGap={28}
                                        tick={{ fontSize: 12 }}
                                        tickMargin={10}
                                    />

                                    <YAxis
                                        width={105}
                                        tickFormatter={formatNumber}
                                        tick={{ fontSize: 12 }}
                                    />

                                    {hasCurrentForecast && (
                                        <ReferenceArea
                                            x1={latestActual.month}
                                            x2={predictions.at(-1).month}
                                            fill={FORECAST_COLOR}
                                            fillOpacity={0.08}
                                            strokeOpacity={0}
                                        />
                                    )}

                                    {hasCurrentForecast && (
                                        <ReferenceLine
                                            x={latestActual.month}
                                            stroke="#94a3b8"
                                            strokeDasharray="4 4"
                                        />
                                    )}

                                    <Tooltip
                                        content={
                                            <PriceTooltip
                                                currency={currency}
                                                unit={unit}
                                            />
                                        }
                                    />

                                    <Legend />

                                    <Line
                                        name="Actual Price"
                                        type="linear"
                                        dataKey="actualPrice"
                                        stroke={ACTUAL_COLOR}
                                        strokeWidth={2}
                                        dot={{ r: 3 }}
                                        activeDot={{ r: 5 }}
                                        connectNulls={false}
                                        isAnimationActive={false}
                                    />

                                    {hasCurrentForecast && (
                                        <Line
                                            name="Forecast Price"
                                            type="linear"
                                            dataKey="forecastPrice"
                                            stroke={FORECAST_COLOR}
                                            strokeWidth={2}
                                            strokeDasharray="6 4"
                                            dot={<ForecastDot />}
                                            activeDot={false}
                                            connectNulls={false}
                                            isAnimationActive={false}
                                        />
                                    )}
                                </LineChart>
                            </ResponsiveContainer>
                        </div>
                    </div>
                );
            })}
        </section>
    );
}

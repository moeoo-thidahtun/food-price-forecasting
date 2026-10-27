/*
Each unit gets its own chart so prices for different quantities
are not joined together.
 */

import {
    CartesianGrid,
    Line,
    LineChart,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from "recharts";

import { formatMonth, formatNumber } from "../utils/formatters";

export default function MonitoringChart({ data }) {
    const groups = new Map();

    for (const row of data) {
        if (!groups.has(row.unit)) {
            groups.set(row.unit, []);
        }

        groups.get(row.unit).push({
            month: row.month,
            representativePrice: Number(row.representativePrice),
        });
    }

    return (
        <section className="card" aria-labelledby="chart-heading">
            <h2 id="chart-heading">Monthly price trend</h2>

            <p className="section-description">
                Regional representative prices in MMK. Different units are shown
                separately.
            </p>

            {Array.from(groups.entries()).map(([unit, observations]) => (
                <div className="chart-panel" key={unit}>
                    <h3>Unit: {unit}</h3>

                    <div
                        className="chart-container"
                        role="group"
                        aria-label={`Monthly representative price chart for ${unit}. Exact values appear in the table below.`}
                    >
                        <ResponsiveContainer width="100%" height="100%">
                            <LineChart
                                data={observations}
                                margin={{ top: 12, right: 20, bottom: 12, left: 8 }}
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

                                <Tooltip
                                    labelFormatter={formatMonth}
                                    formatter={(value) => [
                                        formatNumber(value),
                                        "Representative price (MMK)",
                                    ]}
                                />

                                <Line
                                    type="linear"
                                    dataKey="representativePrice"
                                    stroke="#2563eb"
                                    strokeWidth={2}
                                    dot={{ r: 3 }}
                                    activeDot={{ r: 5 }}
                                    isAnimationActive={false}
                                />
                            </LineChart>
                        </ResponsiveContainer>
                    </div>
                </div>
            ))}
        </section>
    );
}

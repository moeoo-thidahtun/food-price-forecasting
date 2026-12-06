import { useEffect, useState } from "react";

import MonitoringFilters from "./components/MonitoringFilters";
import MonitoringChart from "./components/MonitoringChart";
import MonitoringTable from "./components/MonitoringTable";
import ForecastStatus from "./components/ForecastStatus";
import ForecastSummary from "./components/ForecastSummary";

import {
  getFoods,
  getMonitoring,
  getRegions,
} from "./services/monitoringApi";

import { getLatestForecast } from "./services/forecastApi";
import { formatMonth } from "./utils/formatters";

import "./App.css";

function getMonthIndex(value) {
  const [year, month] = value.slice(0, 7).split("-").map(Number);

  return year * 12 + month - 1;
}

export default function App() {
  const [regions, setRegions] = useState([]);
  const [foods, setFoods] = useState([]);

  const [regionId, setRegionId] = useState("");
  const [foodId, setFoodId] = useState("");

  const [filtersLoading, setFiltersLoading] = useState(true);
  const [filtersError, setFiltersError] = useState("");

  const [monitoringResult, setMonitoringResult] = useState({
    selectionKey: "",
    data: [],
  });

  const [monitoringLoading, setMonitoringLoading] = useState(false);
  const [monitoringError, setMonitoringError] = useState("");

  const [forecastResult, setForecastResult] = useState({
    selectionKey: "",
    units: {},
  });

  const [timeRange, setTimeRange] = useState("120");
  const [tablePage, setTablePage] = useState(1);

  const selectionKey = JSON.stringify([regionId, foodId]);

  const monitoringData =
      monitoringResult.selectionKey === selectionKey
          ? monitoringResult.data
          : [];

  // Previous selections' forecasts are never exposed to the components.
  const forecastStates =
      forecastResult.selectionKey === selectionKey
          ? forecastResult.units
          : {};

  useEffect(() => {
    const controller = new AbortController();

    async function loadFilters() {
      try {
        const [regionData, foodData] = await Promise.all([
          getRegions(controller.signal),
          getFoods(controller.signal),
        ]);

        if (controller.signal.aborted) {
          return;
        }

        setRegions(regionData);
        setFoods(foodData);
      } catch (error) {
        if (!controller.signal.aborted) {
          setFiltersError(error.message);
        }
      } finally {
        if (!controller.signal.aborted) {
          setFiltersLoading(false);
        }
      }
    }

    loadFilters();

    return () => controller.abort();
  }, []);

  useEffect(() => {
    if (!regionId || !foodId) {
      return;
    }

    const controller = new AbortController();

    async function loadMonitoring() {
      try {
        const data = await getMonitoring(
            regionId,
            foodId,
            controller.signal,
        );

        if (controller.signal.aborted) {
          return;
        }

        const sortedData = [...data].sort(
            (a, b) =>
                a.month.localeCompare(b.month) ||
                a.unit.localeCompare(b.unit),
        );

        setMonitoringResult({
          selectionKey,
          data: sortedData,
        });
      } catch (error) {
        if (!controller.signal.aborted) {
          setMonitoringError(error.message);
        }
      } finally {
        if (!controller.signal.aborted) {
          setMonitoringLoading(false);
        }
      }
    }

    loadMonitoring();

    return () => controller.abort();
  }, [regionId, foodId, selectionKey]);

  useEffect(() => {
    if (
        !regionId ||
        !foodId ||
        monitoringResult.selectionKey !== selectionKey
    ) {
      return;
    }

    const units = [
      ...new Set(
          monitoringResult.data.map((row) => row.unit),
      ),
    ];

    const controller = new AbortController();

    async function loadForecast(unit) {
      let nextState;

      try {
        const forecast = await getLatestForecast(
            regionId,
            foodId,
            unit,
            controller.signal,
        );

        nextState = {
          forecast,
          loading: false,
          error: "",
        };
      } catch (error) {
        if (controller.signal.aborted) {
          return;
        }

        nextState = {
          forecast: null,
          loading: false,
          error: error.message,
        };
      }

      if (controller.signal.aborted) {
        return;
      }

      setForecastResult((previous) => ({
        selectionKey,
        units: {
          ...(previous.selectionKey === selectionKey
              ? previous.units
              : {}),
          [unit]: nextState,
        },
      }));
    }

    for (const unit of units) {
      loadForecast(unit);
    }

    return () => controller.abort();
  }, [regionId, foodId, selectionKey, monitoringResult]);

  function handleRegionChange(value) {
    setRegionId(value);

    setMonitoringResult({
      selectionKey: "",
      data: [],
    });

    setForecastResult({
      selectionKey: "",
      units: {},
    });

    setMonitoringError("");
    setMonitoringLoading(Boolean(value && foodId));
    setTablePage(1);
  }

  function handleFoodChange(value) {
    setFoodId(value);

    setMonitoringResult({
      selectionKey: "",
      data: [],
    });

    setForecastResult({
      selectionKey: "",
      units: {},
    });

    setMonitoringError("");
    setMonitoringLoading(Boolean(regionId && value));
    setTablePage(1);
  }

  function handleTimeRangeChange(value) {
    setTimeRange(value);
    setTablePage(1);
  }

  const hasSelection = Boolean(regionId && foodId);

  const selectedRegion = regions.find(
      (region) => String(region.regionId) === regionId,
  );

  const selectedFood = foods.find(
      (food) => String(food.foodId) === foodId,
  );

  const forecastUnits = [
    ...new Set(monitoringData.map((row) => row.unit)),
  ];

  // The full history is sorted oldest to newest.
  const latestActualMonths = {};

  for (const row of monitoringData) {
    latestActualMonths[row.unit] = row.month;
  }

  const latestMonth =
      monitoringData[monitoringData.length - 1]?.month;

  const latestMonthIndex = latestMonth
      ? getMonthIndex(latestMonth)
      : null;

  const filteredData =
      timeRange === "all"
          ? monitoringData
          : monitoringData.filter((row) => {
            const firstMonthIndex =
                latestMonthIndex - Number(timeRange) + 1;

            return getMonthIndex(row.month) >= firstMonthIndex;
          });

  const firstVisibleMonth = filteredData[0]?.month;

  const lastVisibleMonth =
      filteredData[filteredData.length - 1]?.month;

  const showResults =
      hasSelection &&
      !monitoringLoading &&
      !monitoringError &&
      monitoringData.length > 0;

  return (
      <main className="dashboard">
        <header className="page-header">
          <p className="eyebrow">
            Myanmar · Regional Food Price Monitoring & Forecasting
          </p>

          <h1>
            Monitoring and Forecasting System for Staple Food Price
            Spikes in Myanmar
          </h1>

          <p className="page-description">
            Explore monthly regional food prices and detected price
            spikes.
          </p>
        </header>

        <MonitoringFilters
            regions={regions}
            foods={foods}
            regionId={regionId}
            foodId={foodId}
            disabled={filtersLoading || Boolean(filtersError)}
            onRegionChange={handleRegionChange}
            onFoodChange={handleFoodChange}
        />

        {filtersLoading && (
            <p className="message" role="status">
              Loading regions and foods…
            </p>
        )}

        {filtersError && (
            <div className="message error-message" role="alert">
              {filtersError} Refresh the page to try again.
            </div>
        )}

        {!filtersLoading &&
            !filtersError &&
            (regions.length === 0 || foods.length === 0) && (
                <p className="message" role="status">
                  No regions or foods are available from the backend.
                </p>
            )}

        {!filtersLoading &&
            !filtersError &&
            regions.length > 0 &&
            foods.length > 0 &&
            !hasSelection && (
                <p className="message" role="status">
                  Select a region and food to view monitoring data.
                </p>
            )}

        {hasSelection && (
            <p className="selection-summary">
              <strong>{selectedRegion?.regionName}</strong>
              <span aria-hidden="true"> / </span>
              <strong>{selectedFood?.foodName}</strong>
            </p>
        )}

        {monitoringLoading && (
            <p className="message" role="status">
              Loading monitoring data…
            </p>
        )}

        {monitoringError && (
            <div className="message error-message" role="alert">
              {monitoringError} Change a selection to try again.
            </div>
        )}

        {hasSelection &&
            !monitoringLoading &&
            !monitoringError &&
            monitoringData.length === 0 && (
                <p className="message" role="status">
                  No monitoring data available.
                </p>
            )}

        {showResults && (
            <>
              <section aria-labelledby="forecast-status-heading">
                <h2 id="forecast-status-heading">
                  Saved forecast availability
                </h2>

                {forecastUnits.map((unit) => (
                    <ForecastStatus
                        key={JSON.stringify([
                          regionId,
                          foodId,
                          unit,
                        ])}
                        unit={unit}
                        forecastState={forecastStates[unit]}
                        latestActualMonth={
                          latestActualMonths[unit]
                        }
                    />
                ))}
              </section>

              <section
                  className="card"
                  aria-labelledby="time-range-heading"
              >
                <h2 id="time-range-heading">Time range</h2>

                <div className="range-controls">
                  <div className="field">
                    <label htmlFor="time-range">
                      Chart and table range
                    </label>

                    <select
                        id="time-range"
                        value={timeRange}
                        onChange={(event) =>
                            handleTimeRangeChange(
                                event.target.value,
                            )
                        }
                    >
                      <option value="12">
                        Last 1 Year
                      </option>
                      <option value="60">
                        Last 5 Years
                      </option>
                      <option value="120">
                        Last 10 Years
                      </option>
                      <option value="all">
                        All Available Data
                      </option>
                    </select>
                  </div>

                  <p className="range-summary">
                    Latest available month:{" "}
                    <strong>
                      {formatMonth(latestMonth)}
                    </strong>
                  </p>
                </div>

                {filteredData.length > 0 && (
                    <p className="range-summary range-period">
                      Showing available records from{" "}
                      <strong>
                        {formatMonth(firstVisibleMonth)}
                      </strong>
                      {" through "}
                      <strong>
                        {formatMonth(lastVisibleMonth)}
                      </strong>.
                    </p>
                )}
              </section>

              {filteredData.length > 0 ? (
                  <>
                    <MonitoringChart
                        data={filteredData}
                        allData={monitoringData}
                        forecastStates={forecastStates}
                    />

                    {forecastUnits.map((unit) => (
                        <ForecastSummary
                            key={JSON.stringify([
                              regionId,
                              foodId,
                              unit,
                            ])}
                            unit={unit}
                            forecastState={forecastStates[unit]}
                            latestActualMonth={
                              latestActualMonths[unit]
                            }
                        />
                    ))}

                    <MonitoringTable
                        data={filteredData}
                        page={tablePage}
                        onPageChange={setTablePage}
                    />
                  </>
              ) : (
                  <p className="message" role="status">
                    No monitoring data available for this range.
                  </p>
              )}
            </>
        )}
      </main>
  );
}

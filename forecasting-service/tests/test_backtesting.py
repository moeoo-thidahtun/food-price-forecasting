from types import SimpleNamespace

import numpy as np
import pandas as pd
import pytest

import evaluation.backtesting as backtesting
from evaluation.backtesting import (
    CANDIDATES,
    calculate_mape,
    matched_comparisons,
    origins_for_period,
    run_period,
    select_candidate,
    summarize,
)


def make_data(months=80):
    index = pd.date_range(
        "2015-01-01",
        periods=months,
        freq="MS",
        name="month",
    )

    time = np.arange(months, dtype="float64")

    rainfall = 50.0 + 10.0 * np.sin(2 * np.pi * time / 12)
    conflict = 3.0 + np.sin(time / 5)
    exchange = 1000.0 + 2.0 * time + 3.0 * np.cos(time / 7)

    price = (
            100.0
            + 0.5 * time
            + 0.04 * rainfall
            + 2.0 * conflict
            + 0.02 * exchange
            + np.sin(time / 3)
    )

    return pd.DataFrame(
        {
            "foodPrice": price,
            "rainfallMm": rainfall,
            "conflictEvents": conflict,
            "exchangeRate": exchange,
        },
        index=index,
    )


def stub_models(monkeypatch):
    calls = []

    def external(request, **options):
        months = pd.DatetimeIndex(
            request.forecastMonths,
            freq="MS",
            name="month",
        )

        predicted = pd.DataFrame(
            {
                "rainfallMm": [1.0, 2.0, 3.0],
                "conflictEvents": [0.5, 1.0, 1.5],
                "exchangeRate": [1100.0, 1101.0, 1102.0],
            },
            index=months,
        )

        calls.append(("external", request, predicted, options))
        return predicted, {}

    def food(request, future_external, **options):
        assert future_external is calls[-1][2]
        calls.append(("foodPrice", request, future_external, options))

        prediction = pd.Series(
            [150.0, 151.0, 152.0],
            index=future_external.index,
            name="foodPrice",
        )

        metadata = SimpleNamespace(
            model_dump=lambda: {
                "modelName": "ARIMAX",
                "parameters": {"purpose": "test"},
            }
        )

        return prediction, metadata

    monkeypatch.setattr(
        backtesting,
        "forecast_external_factors",
        external,
    )

    monkeypatch.setattr(
        backtesting,
        "forecast_food_prices",
        food,
    )

    return calls


def test_actual_current_pipeline_one_origin():
    data = make_data()
    cutoff = data.index[59]

    pairs, runs = run_period(
        data,
        cutoff + pd.DateOffset(months=1),
        cutoff + pd.DateOffset(months=3),
        {"current": CANDIDATES["current"]},
        10,
        145,
        "KG",
        )

    current_runs = runs.loc[runs["method"] == "current"]

    assert current_runs["status"].tolist() == ["success"], (
        current_runs[["stage", "error"]].to_dict("records")
    )

    current_pairs = pairs.loc[pairs["method"] == "current"]

    assert len(current_pairs) == 3
    assert np.isfinite(current_pairs["prediction"]).all()
    assert (current_pairs["prediction"] > 0).all()


def test_origin_horizons_stay_inside_period():
    start = pd.Timestamp("2020-01-01")
    end = pd.Timestamp("2020-12-01")
    origins = origins_for_period(start, end)

    assert len(origins) == 10

    for origin in origins:
        assert origin + pd.DateOffset(months=1) >= start
        assert origin + pd.DateOffset(months=3) <= end


def test_uses_predicted_exogenous_data_and_selected_orders(monkeypatch):
    calls = stub_models(monkeypatch)
    data = make_data()
    cutoff = data.index[59]

    pairs, runs = run_period(
        data,
        cutoff + pd.DateOffset(months=1),
        cutoff + pd.DateOffset(months=3),
        {"food_simpler": CANDIDATES["food_simpler"]},
        10,
        145,
        "KG",
        )

    assert [call[0] for call in calls] == [
        "external",
        "foodPrice",
    ]

    request = calls[0][1]

    assert request.history[-1].month == cutoff.date()
    assert calls[1][2] is calls[0][2]
    assert calls[1][3]["order"] == (1, 1, 0)

    assert calls[0][3]["rainfall_order"] == (1, 0, 1)

    current = pairs.loc[pairs["method"] == "food_simpler"]
    assert current["prediction"].tolist() == [150.0, 151.0, 152.0]

    assert runs.loc[
               runs["method"] == "food_simpler", "status"
           ].tolist() == ["success"]


def test_mape_counts_missing_zero_and_invalid_values():
    result = calculate_mape(
        [100.0, 200.0, np.nan, 0.0, -1.0, 300.0],
        [110.0, 180.0, 1.0, 1.0, 1.0, np.nan],
    )

    assert result["mape"] == pytest.approx(10.0)
    assert result["evaluated_pairs"] == 2
    assert result["scoreable_pairs"] == 3
    assert result["missing_actual_pairs"] == 1
    assert result["zero_actual_pairs"] == 1
    assert result["invalid_actual_pairs"] == 1
    assert result["unscored_valid_actual_pairs"] == 1
    assert result["coverage"] == pytest.approx(2 / 3)


def test_mape_is_unavailable_without_valid_pairs():
    result = calculate_mape(
        [np.nan, 0.0],
        [100.0, 100.0],
    )

    assert result["mape"] is None
    assert result["evaluated_pairs"] == 0
    assert result["coverage"] is None


@pytest.mark.parametrize("failure_stage", ["external", "foodPrice"])
def test_model_failures_are_recorded_separately(
        monkeypatch,
        failure_stage,
):
    calls = stub_models(monkeypatch)
    data = make_data()
    cutoff = data.index[59]

    def fail(*args, **kwargs):
        raise ValueError("controlled fitting failure")

    if failure_stage == "external":
        monkeypatch.setattr(
            backtesting,
            "forecast_external_factors",
            fail,
        )
    else:
        monkeypatch.setattr(
            backtesting,
            "forecast_food_prices",
            fail,
        )

    pairs, runs = run_period(
        data,
        cutoff + pd.DateOffset(months=1),
        cutoff + pd.DateOffset(months=3),
        {"current": CANDIDATES["current"]},
        10,
        145,
        "KG",
        )

    current_run = runs.loc[runs["method"] == "current"].iloc[0]

    assert current_run["status"] == "failed"
    assert current_run["stage"] == failure_stage
    assert "controlled fitting failure" in current_run["error"]

    current_pairs = pairs.loc[pairs["method"] == "current"]
    assert current_pairs["prediction"].isna().all()

    summary = summarize(pairs, runs)
    current_summary = summary.loc[
        summary["method"] == "current"
        ].iloc[0]

    assert current_summary["failed_origins"] == 1
    assert current_summary["coverage"] == 0

    assert select_candidate(summary) is None

    if failure_stage == "external":
        assert calls == []


def test_seasonal_naive_does_not_replace_missing_reference(monkeypatch):
    stub_models(monkeypatch)
    data = make_data()
    cutoff = data.index[59]

    reference = cutoff + pd.DateOffset(months=1 - 12)
    data.loc[reference, "foodPrice"] = np.nan

    pairs, runs = run_period(
        data,
        cutoff + pd.DateOffset(months=1),
        cutoff + pd.DateOffset(months=3),
        {"current": CANDIDATES["current"]},
        10,
        145,
        "KG",
        )

    seasonal = pairs.loc[
        pairs["method"] == "seasonal_naive"
        ]

    assert pd.isna(seasonal.iloc[0]["prediction"])
    assert seasonal.iloc[0]["status"] == "unavailable"
    assert seasonal.iloc[1:]["prediction"].notna().all()


def test_comparison_uses_identical_pairs():
    origin = pd.Timestamp("2020-01-01")

    records = []

    values = {
        "current": [110.0, 300.0],
        "naive": [120.0, np.nan],
        "seasonal_naive": [90.0, 200.0],
    }

    for method, predictions in values.items():
        for horizon, (actual, prediction) in enumerate(
                zip([100.0, 200.0], predictions),
                start=1,
        ):
            records.append(
                {
                    "method": method,
                    "origin": origin,
                    "month": origin + pd.DateOffset(months=horizon),
                    "horizon": horizon,
                    "actual": actual,
                    "prediction": prediction,
                    "status": (
                        "success"
                        if np.isfinite(prediction)
                        else "unavailable"
                    ),
                }
            )

    comparisons = matched_comparisons(pd.DataFrame(records))

    naive = comparisons.loc[
        comparisons["baseline"] == "naive"
        ].iloc[0]

    assert naive["matched_pairs"] == 1
    assert naive["model_matched_mape"] == pytest.approx(10.0)
    assert naive["baseline_matched_mape"] == pytest.approx(20.0)

    assert naive["model_coverage"] == 1.0
    assert naive["baseline_coverage"] == 0.5


def test_selection_does_not_reward_incomplete_coverage():
    summary = pd.DataFrame(
        [
            {
                "method": "current",
                "scoreable_pairs": 30,
                "evaluated_pairs": 29,
                "available_pair_mape": 1.0,
            },
            {
                "method": "food_simpler",
                "scoreable_pairs": 30,
                "evaluated_pairs": 30,
                "available_pair_mape": 5.0,
            },
            {
                "method": "naive",
                "scoreable_pairs": 30,
                "evaluated_pairs": 30,
                "available_pair_mape": 0.5,
            },
        ]
    )

    assert select_candidate(summary) == "food_simpler"

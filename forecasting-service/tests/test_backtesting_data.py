import numpy as np
import pandas as pd
import pytest

from evaluation.data import (
    chronological_periods,
    load_unfilled_csv,
    prepare_fold,
)


def make_data(months=160):
    index = pd.date_range(
        "2010-01-01",
        periods=months,
        freq="MS",
        name="month",
    )

    time = np.arange(months, dtype="float64")

    return pd.DataFrame(
        {
            "foodPrice": 100.0 + time,
            "rainfallMm": 10.0 + time,
            "conflictEvents": 2.0 + time % 3,
            "exchangeRate": 1000.0 + time,
        },
        index=index,
    )


def test_csv_preserves_gaps_and_does_not_impute(tmp_path):
    data = make_data(70)
    data.loc[data.index[10], "rainfallMm"] = np.nan
    data = data.drop(index=data.index[20])

    path = tmp_path / "series.csv"
    data.reset_index().to_csv(path, index=False)

    loaded = load_unfilled_csv(path)

    assert len(loaded) == 70
    assert pd.isna(loaded.iloc[10]["rainfallMm"])
    assert loaded.iloc[20].isna().all()
    assert loaded.index.freqstr == "MS"


def test_csv_rejects_duplicate_months(tmp_path):
    data = make_data(70).reset_index()
    data = pd.concat([data, data.iloc[[0]]])

    path = tmp_path / "duplicate.csv"
    data.to_csv(path, index=False)

    with pytest.raises(ValueError, match="unique"):
        load_unfilled_csv(path)


def test_fold_means_do_not_use_future_observations():
    data = make_data()
    cutoff = data.index[59]

    data.loc[data.index[10], "rainfallMm"] = np.nan

    original = prepare_fold(data, cutoff, 10, 145, "KG")

    changed = data.copy()
    changed.loc[
        changed.index > cutoff,
        ["rainfallMm", "conflictEvents", "exchangeRate"],
    ] = 999999.0

    second = prepare_fold(changed, cutoff, 10, 145, "KG")

    assert original.history == second.history
    assert original.diagnostics == second.diagnostics

    expected_mean = data.loc[:cutoff, "rainfallMm"].mean()

    assert float(original.history[10].rainfallMm) == pytest.approx(
        expected_mean
    )


def test_fold_uses_only_latest_120_calendar_months():
    data = make_data()
    cutoff = data.index[149]

    request = prepare_fold(data, cutoff, 10, 145, "KG")

    assert len(request.history) == 120
    assert request.history[0].month == data.index[30].date()
    assert request.history[-1].month == cutoff.date()

    assert request.forecastMonths == [
        (cutoff + pd.DateOffset(months=step)).date()
        for step in (1, 2, 3)
    ]


def test_fold_preserves_missing_food_prices():
    data = make_data()
    data.loc[data.index[20], "foodPrice"] = np.nan

    request = prepare_fold(data, data.index[59], 10, 145, "KG")

    assert request.history[20].foodPrice is None
    assert request.diagnostics.missingFoodPriceCount == 1
    assert len(request.history) == 60


def test_fold_rejects_missing_cutoff_target():
    data = make_data()
    cutoff = data.index[59]
    data.loc[cutoff, "foodPrice"] = np.nan

    with pytest.raises(ValueError, match="Cutoff"):
        prepare_fold(data, cutoff, 10, 145, "KG")


def test_fold_rejects_missing_external_history():
    data = make_data()
    cutoff = data.index[59]
    data.loc[:cutoff, "rainfallMm"] = np.nan

    with pytest.raises(ValueError, match="no observed rainfallMm"):
        prepare_fold(data, cutoff, 10, 145, "KG")


def test_periods_are_chronological_and_disjoint():
    data = make_data(80)
    periods = chronological_periods(data)

    validation_start, validation_end = periods["validation"]
    final_start, final_end = periods["final"]

    assert validation_start == data.index[-24]
    assert validation_end == data.index[-13]
    assert final_start == data.index[-12]
    assert final_end == data.index[-1]

    assert validation_end < final_start


def test_short_history_is_not_enough_for_full_evaluation():
    with pytest.raises(ValueError, match="60 calendar"):
        chronological_periods(make_data(37))

from decimal import Decimal
from pydantic import ValidationError

import numpy as np
import pandas as pd
import pytest
from statsmodels.tools.tools import add_constant

from app.models import ForecastPreparationRequest
from app.preparation import prepare_time_series
from app.wire import dumps


def test_prepares_aligned_monthly_series(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)

    food_prices, external_factors, forecast_months = (
        prepare_time_series(request)
    )

    expected_history = pd.date_range(
        start=request.diagnostics.trainingStartMonth,
        periods=len(request.history),
        freq="MS",
        name="month",
    )

    assert isinstance(food_prices, pd.Series)
    assert isinstance(external_factors, pd.DataFrame)

    pd.testing.assert_index_equal(
        food_prices.index,
        expected_history,
    )

    pd.testing.assert_index_equal(
        external_factors.index,
        expected_history,
    )

    assert food_prices.name == "foodPrice"
    assert food_prices.dtype == np.dtype("float64")

    assert list(external_factors.columns) == [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ]

    assert all(
        dtype == np.dtype("float64")
        for dtype in external_factors.dtypes
    )

    assert food_prices.index.freqstr == "MS"
    assert external_factors.index.freqstr == "MS"

    assert food_prices.index.is_unique
    assert food_prices.index.is_monotonic_increasing

    assert forecast_months.freqstr == "MS"


def test_preserves_missing_targets_and_supplied_factors(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)

    food_prices, external_factors, _ = prepare_time_series(
        request
    )

    for row in request.history:
        month = pd.Timestamp(row.month)

        if row.foodPrice is None:
            assert np.isnan(food_prices.loc[month])
        else:
            assert food_prices.loc[month] == float(row.foodPrice)

        assert external_factors.loc[
                   month, "rainfallMm"
               ] == float(row.rainfallMm)

        assert external_factors.loc[
                   month, "conflictEvents"
               ] == float(row.conflictEvents)

        assert external_factors.loc[
                   month, "exchangeRate"
               ] == float(row.exchangeRate)

    assert food_prices.isna().sum() == (
        request.diagnostics.missingFoodPriceCount
    )

    assert not external_factors.isna().any().any()

    # This value was already mean-imputed by Spring Boot.
    assert external_factors.loc[
               pd.Timestamp("2024-10-01"),
               "conflictEvents",
           ] == 2.5


def test_uses_the_requested_future_months(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)

    food_prices, _, forecast_months = prepare_time_series(
        request
    )

    expected_future = pd.DatetimeIndex(
        request.forecastMonths,
        freq="MS",
        name="month",
    )

    pd.testing.assert_index_equal(
        forecast_months,
        expected_future,
    )

    assert forecast_months.strftime("%Y-%m-%d").tolist() == (
        prepared["forecastMonths"]
    )

    assert len(forecast_months) == 3
    assert forecast_months[0] > food_prices.index[-1]

    # Preparation does not append future rows to historical data.
    assert len(food_prices) == len(request.history)
    assert food_prices.index.intersection(forecast_months).empty


def test_preparation_does_not_change_the_request(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)
    original_json = dumps(request)

    food_prices, external_factors, _ = prepare_time_series(
        request
    )

    # Changing the modeling copies must not alter the request.
    food_prices.iloc[0] = 1.0
    external_factors.iloc[0, 0] = 0.0

    assert dumps(request) == original_json


def test_numeric_data_is_accepted_by_statsmodels_tools(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)

    food_prices, external_factors, _ = prepare_time_series(
        request
    )

    assert np.isfinite(
        food_prices.dropna().to_numpy()
    ).all()

    assert np.isfinite(
        external_factors.to_numpy()
    ).all()

    design_matrix = add_constant(
        external_factors,
        has_constant="add",
    )

    pd.testing.assert_index_equal(
        design_matrix.index,
        food_prices.index,
    )

    pd.testing.assert_frame_equal(
        design_matrix[external_factors.columns],
        external_factors,
    )

    assert np.all(design_matrix["const"].to_numpy() == 1.0)


def test_rejects_out_of_range_price_during_request_validation(prepared):
    prepared["history"][0]["foodPrice"] = Decimal("1e1000")

    with pytest.raises(ValidationError) as error:
        ForecastPreparationRequest.model_validate(prepared)

    assert any(
        item["loc"] == ("history", 0, "foodPrice")
        and item["type"] == "finite_number"
        for item in error.value.errors()
    )

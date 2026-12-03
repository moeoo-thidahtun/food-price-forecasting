from types import SimpleNamespace
from unittest.mock import Mock

import numpy as np
import pandas as pd
import pytest

import app.food_price_forecasting as food_price_forecasting
from app.external_forecasting import forecast_external_factors
from app.models import ForecastPreparationRequest
from app.preparation import prepare_time_series
from app.wire import dumps


def test_actual_arimax_forecasts_the_step2_fixture(prepared):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    original_request = dumps(request)

    future_factors, _ = forecast_external_factors(request)
    original_future = future_factors.copy(deep=True)

    forecasts, information = (
        food_price_forecasting.forecast_food_prices(
            request,
            future_factors,
        )
    )

    _, _, expected_months = prepare_time_series(request)

    assert isinstance(forecasts, pd.Series)
    assert forecasts.name == "foodPrice"
    assert forecasts.dtype == np.dtype("float64")
    assert len(forecasts) == 3

    pd.testing.assert_index_equal(
        forecasts.index,
        expected_months,
    )

    assert forecasts.index.freqstr == "MS"
    assert forecasts.index.is_unique
    assert forecasts.index.is_monotonic_increasing

    assert forecasts.index.strftime(
        "%Y-%m-%d"
    ).tolist() == prepared["forecastMonths"]

    assert np.isfinite(forecasts.to_numpy()).all()
    assert (forecasts > 0).all()

    assert information.modelName == "ARIMAX"

    assert information.parameters["order"] == (
        "(1, 1, 1)"
    )

    assert information.parameters["seasonalOrder"] == (
        "(0, 0, 0, 0)"
    )

    assert information.parameters["exogenousFactors"] == (
        "rainfallMm,conflictEvents,exchangeRate"
    )

    assert all(
        isinstance(value, str)
        for value in information.parameters.values()
    )

    assert dumps(request) == original_request

    pd.testing.assert_frame_equal(
        future_factors,
        original_future,
    )


@pytest.fixture
def model_stub(monkeypatch, prepared):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    food_prices, historical_factors, future_months = (
        prepare_time_series(request)
    )

    # Controlled test inputs, not actual external-factor predictions.
    future_factors = pd.DataFrame(
        {
            "rainfallMm": [10.0, 11.0, 12.0],
            "conflictEvents": [2.0, 2.5, 3.0],
            "exchangeRate": [2000.0, 2010.0, 2020.0],
        },
        index=future_months,
        dtype="float64",
    )

    fitted = SimpleNamespace(
        mle_retvals={"converged": True},
        params=np.array([0.1, 0.2, 1.0]),
        llf=-10.0,
        forecast=Mock(
            return_value=pd.Series(
                [1100.0, 1110.0, 1120.0],
                index=future_months,
                dtype="float64",
            )
        ),
    )

    model = Mock(
        fit=Mock(return_value=fitted)
    )

    constructor = Mock(return_value=model)

    monkeypatch.setattr(
        food_price_forecasting,
        "SARIMAX",
        constructor,
    )

    return SimpleNamespace(
        request=request,
        food_prices=food_prices,
        historical_factors=historical_factors,
        future_months=future_months,
        future_factors=future_factors,
        fitted=fitted,
        model=model,
        constructor=constructor,
    )


def test_uses_all_regressors_and_preserves_missing_prices(
        model_stub,
):
    original_request = dumps(model_stub.request)
    original_future = model_stub.future_factors.copy(deep=True)

    forecasts, _ = (
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )
    )

    constructor_call = model_stub.constructor.call_args

    supplied_target = constructor_call.args[0]
    supplied_history = constructor_call.kwargs["exog"]

    pd.testing.assert_series_equal(
        supplied_target,
        model_stub.food_prices,
    )

    pd.testing.assert_frame_equal(
        supplied_history,
        model_stub.historical_factors,
    )

    assert len(supplied_target) == len(
        model_stub.request.history
    )

    assert supplied_target.isna().sum() == (
        model_stub.request.diagnostics.missingFoodPriceCount
    )

    assert np.isnan(
        supplied_target.loc[pd.Timestamp("2024-10-01")]
    )

    assert list(supplied_history.columns) == [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ]

    assert constructor_call.kwargs["order"] == (
        1,
        1,
        1,
    )

    assert constructor_call.kwargs["seasonal_order"] == (
        0,
        0,
        0,
        0,
    )

    assert constructor_call.kwargs["trend"] == "n"
    assert constructor_call.kwargs["missing"] == "none"

    assert constructor_call.kwargs[
               "simple_differencing"
           ] is False

    model_stub.model.fit.assert_called_once_with(
        method="powell",
        maxiter=300,
        disp=False,
        cov_type="none",
    )

    forecast_call = model_stub.fitted.forecast.call_args

    assert forecast_call.kwargs["steps"] == 3

    pd.testing.assert_frame_equal(
        forecast_call.kwargs["exog"],
        model_stub.future_factors,
    )

    assert forecasts.tolist() == [
        1100.0,
        1110.0,
        1120.0,
    ]

    assert dumps(model_stub.request) == original_request

    pd.testing.assert_frame_equal(
        model_stub.future_factors,
        original_future,
    )


@pytest.mark.parametrize(
    "mutation",
    [
        "not_dataframe",
        "missing_column",
        "extra_column",
        "wrong_column_order",
        "two_rows",
        "four_rows",
        "string_index",
        "reversed_dates",
        "duplicate_dates",
        "wrong_months",
        "numeric_strings",
        "boolean_values",
        "complex_values",
    ],
)
def test_rejects_invalid_future_structure(
        model_stub,
        mutation,
):
    future = model_stub.future_factors.copy(deep=True)

    if mutation == "not_dataframe":
        future = future.to_numpy()

    elif mutation == "missing_column":
        future = future.drop(columns=["rainfallMm"])

    elif mutation == "extra_column":
        future["unexpected"] = 1.0

    elif mutation == "wrong_column_order":
        future = future[
            [
                "exchangeRate",
                "conflictEvents",
                "rainfallMm",
            ]
        ]

    elif mutation == "two_rows":
        future = future.iloc[:2]

    elif mutation == "four_rows":
        future = pd.concat(
            [future, future.iloc[[-1]]]
        )

    elif mutation == "string_index":
        future.index = future.index.strftime(
            "%Y-%m-%d"
        )

    elif mutation == "reversed_dates":
        future = future.iloc[::-1]

    elif mutation == "duplicate_dates":
        future.index = pd.DatetimeIndex(
            [
                model_stub.future_months[0],
                model_stub.future_months[0],
                model_stub.future_months[2],
            ]
        )

    elif mutation == "wrong_months":
        future.index = pd.date_range(
            start=model_stub.future_months[1],
            periods=3,
            freq="MS",
        )

    elif mutation == "numeric_strings":
        future["rainfallMm"] = (
            future["rainfallMm"].astype(str)
        )

    elif mutation == "boolean_values":
        future["rainfallMm"] = [True, False, True]

    else:
        future["rainfallMm"] = [
            1 + 1j,
            2 + 1j,
            3 + 1j,
            ]

    with pytest.raises(
            ValueError,
            match="Future external factors",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            future,
        )

    model_stub.constructor.assert_not_called()


@pytest.mark.parametrize(
    "column",
    [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ],
)
@pytest.mark.parametrize(
    "value",
    [np.nan, np.inf, -np.inf],
)
def test_rejects_nonfinite_future_values(
        model_stub,
        column,
        value,
):
    future = model_stub.future_factors.copy(deep=True)
    future.loc[future.index[0], column] = value

    with pytest.raises(
            ValueError,
            match="Future external factors.*finite",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            future,
        )

    model_stub.constructor.assert_not_called()


@pytest.mark.parametrize(
    "column,value",
    [
        ("rainfallMm", -1.0),
        ("conflictEvents", -1.0),
        ("exchangeRate", 0.0),
        ("exchangeRate", -1.0),
    ],
)
def test_rejects_invalid_future_bounds(
        model_stub,
        column,
        value,
):
    future = model_stub.future_factors.copy(deep=True)
    future.loc[future.index[0], column] = value

    with pytest.raises(
            ValueError,
            match="Future external factors",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            future,
        )

    model_stub.constructor.assert_not_called()


def test_accepts_zero_rainfall_and_fractional_conflict(
        model_stub,
):
    future = model_stub.future_factors.copy(deep=True)

    future["rainfallMm"] = [0.0, 0.0, 1.0]
    future["conflictEvents"] = [0.0, 0.5, 2.5]

    forecasts, _ = (
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            future,
        )
    )

    assert len(forecasts) == 3

    pd.testing.assert_frame_equal(
        model_stub.fitted.forecast.call_args.kwargs["exog"],
        future,
    )


def test_rejects_misaligned_historical_series(
        model_stub,
        monkeypatch,
):
    monkeypatch.setattr(
        food_price_forecasting,
        "prepare_time_series",
        Mock(
            return_value=(
                model_stub.food_prices,
                model_stub.historical_factors.iloc[::-1],
                model_stub.future_months,
            )
        ),
    )

    with pytest.raises(
            ValueError,
            match="Historical.*not aligned",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )

    model_stub.constructor.assert_not_called()


@pytest.mark.parametrize(
    "value",
    [0.0, -1.0],
)
def test_rejects_nonpositive_food_price_predictions(
        model_stub,
        value,
):
    model_stub.fitted.forecast.return_value.iloc[0] = value

    with pytest.raises(
            ValueError,
            match="foodPrice.*strictly positive",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


@pytest.mark.parametrize(
    "value",
    [np.nan, np.inf, -np.inf],
)
def test_rejects_nonfinite_food_price_predictions(
        model_stub,
        value,
):
    model_stub.fitted.forecast.return_value.iloc[0] = value

    with pytest.raises(
            ValueError,
            match="foodPrice.*nonfinite food-price predictions",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


def test_reports_model_fitting_failure(model_stub):
    model_stub.model.fit.side_effect = RuntimeError(
        "test fitting failure"
    )

    with pytest.raises(
            ValueError,
            match="foodPrice.*test fitting failure",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )

    model_stub.fitted.forecast.assert_not_called()


def test_rejects_nonconverged_model(model_stub):
    model_stub.fitted.mle_retvals["converged"] = False

    with pytest.raises(
            ValueError,
            match="foodPrice.*did not converge",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )

    model_stub.fitted.forecast.assert_not_called()


@pytest.mark.parametrize(
    "value",
    [np.nan, np.inf, -np.inf],
)
def test_rejects_nonfinite_fitted_parameters(
        model_stub,
        value,
):
    model_stub.fitted.params = np.array([value])

    with pytest.raises(
            ValueError,
            match="foodPrice.*nonfinite parameters",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


@pytest.mark.parametrize(
    "value",
    [np.nan, np.inf, -np.inf],
)
def test_rejects_nonfinite_likelihood(
        model_stub,
        value,
):
    model_stub.fitted.llf = value

    with pytest.raises(
            ValueError,
            match="foodPrice.*nonfinite likelihood",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


def test_reports_forecast_failure(model_stub):
    model_stub.fitted.forecast.side_effect = RuntimeError(
        "test forecast failure"
    )

    with pytest.raises(
            ValueError,
            match="foodPrice.*test forecast failure",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


def test_rejects_wrong_forecast_length(model_stub):
    model_stub.fitted.forecast.return_value = pd.Series(
        [1100.0, 1110.0],
        index=model_stub.future_months[:2],
    )

    with pytest.raises(
            ValueError,
            match="foodPrice.*unexpected forecast length",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


def test_rejects_wrong_forecast_dates(model_stub):
    wrong_months = pd.date_range(
        start=model_stub.future_months[1],
        periods=3,
        freq="MS",
        name="month",
    )

    model_stub.fitted.forecast.return_value = pd.Series(
        [1100.0, 1110.0, 1120.0],
        index=wrong_months,
    )

    with pytest.raises(
            ValueError,
            match="foodPrice.*forecast dates",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )


def test_rejects_undated_predictions(model_stub):
    model_stub.fitted.forecast.return_value = np.array(
        [1100.0, 1110.0, 1120.0]
    )

    with pytest.raises(
            ValueError,
            match="foodPrice.*dated forecast series",
    ):
        food_price_forecasting.forecast_food_prices(
            model_stub.request,
            model_stub.future_factors,
        )

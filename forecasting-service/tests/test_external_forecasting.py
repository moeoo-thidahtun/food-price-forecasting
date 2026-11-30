import logging
from types import SimpleNamespace
from unittest.mock import Mock

import numpy as np
import pandas as pd
import pytest

import app.external_forecasting as external_forecasting
from app.models import ForecastPreparationRequest
from app.preparation import prepare_time_series
from app.wire import dumps


def test_actual_models_forecast_the_step2_fixture(prepared):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    original_request = dumps(request)

    _, _, expected_months = prepare_time_series(request)

    forecasts, models = (
        external_forecasting.forecast_external_factors(
            request
        )
    )

    assert forecasts.shape == (3, 3)

    assert list(forecasts.columns) == [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ]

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

    assert all(
        dtype == np.dtype("float64")
        for dtype in forecasts.dtypes
    )

    assert np.isfinite(
        forecasts.to_numpy()
    ).all()

    assert (
            forecasts["rainfallMm"] >= 0
    ).all()

    assert (
            forecasts["conflictEvents"] >= 0
    ).all()

    assert (
            forecasts["exchangeRate"] > 0
    ).all()

    assert set(models) == {
        "rainfall",
        "conflict",
        "exchangeRate",
    }

    assert models["rainfall"].modelName == "SARIMA"

    assert models["rainfall"].parameters["order"] == (
        "(1, 0, 1)"
    )

    assert models["rainfall"].parameters[
               "seasonalOrder"
           ] == "(1, 1, 1, 12)"

    assert models["conflict"].modelName == "ARIMA"

    assert models["conflict"].parameters["order"] == (
        "(1, 0, 1)"
    )

    assert models["exchangeRate"].modelName == "ARIMA"

    assert models["exchangeRate"].parameters[
               "order"
           ] == "(1, 1, 1)"

    for information in models.values():
        assert all(
            isinstance(value, str)
            for value in information.parameters.values()
        )

    # Model fitting must not alter the validated request.
    assert dumps(request) == original_request


@pytest.fixture
def model_stubs(monkeypatch, prepared):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    _, history, future_months = prepare_time_series(
        request
    )

    prediction_values = {
        "rainfallMm": [10.0, 20.0, 30.0],
        "conflictEvents": [1.5, 2.5, 3.5],
        "exchangeRate": [2000.0, 2010.0, 2020.0],
    }

    results = {}
    models = {}

    for column, values in prediction_values.items():
        result = SimpleNamespace(
            mle_retvals={"converged": True},
            params=np.array([0.1, 0.2, 1.0]),
            llf=-10.0,
            forecast=Mock(
                return_value=pd.Series(
                    values,
                    index=future_months,
                    dtype="float64",
                )
            ),
        )

        results[column] = result

        models[column] = Mock(
            fit=Mock(return_value=result)
        )

    rainfall_constructor = Mock(
        return_value=models["rainfallMm"]
    )

    arima_constructor = Mock(
        side_effect=[
            models["conflictEvents"],
            models["exchangeRate"],
        ]
    )

    monkeypatch.setattr(
        external_forecasting,
        "SARIMAX",
        rainfall_constructor,
    )

    monkeypatch.setattr(
        external_forecasting,
        "ARIMA",
        arima_constructor,
    )

    return SimpleNamespace(
        request=request,
        history=history,
        future_months=future_months,
        results=results,
        models=models,
        rainfall_constructor=rainfall_constructor,
        arima_constructor=arima_constructor,
    )


def test_reuses_prepared_series_and_configurations(
        model_stubs,
):
    forecasts, models = (
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )
    )

    rainfall_call = (
        model_stubs.rainfall_constructor.call_args
    )

    pd.testing.assert_series_equal(
        rainfall_call.args[0],
        model_stubs.history["rainfallMm"],
    )

    assert rainfall_call.kwargs["order"] == (1, 0, 1)

    assert rainfall_call.kwargs["seasonal_order"] == (
        1,
        1,
        1,
        12,
    )

    conflict_call, exchange_call = (
        model_stubs.arima_constructor.call_args_list
    )

    pd.testing.assert_series_equal(
        conflict_call.args[0],
        model_stubs.history["conflictEvents"],
    )

    pd.testing.assert_series_equal(
        exchange_call.args[0],
        model_stubs.history["exchangeRate"],
    )

    assert conflict_call.kwargs["order"] == (1, 0, 1)
    assert exchange_call.kwargs["order"] == (1, 1, 1)

    assert conflict_call.kwargs["trend"] == "c"
    assert exchange_call.kwargs["trend"] == "n"

    for result in model_stubs.results.values():
        result.forecast.assert_called_once_with(
            steps=3
        )

    assert forecasts["conflictEvents"].tolist() == [
        1.5,
        2.5,
        3.5,
    ]

    for information in models.values():
        assert information.parameters[
                   "clippedNegativeCount"
               ] == "0"

        assert "warnings" not in information.parameters


def test_clips_negative_rainfall_and_conflict(
        model_stubs,
        caplog,
):
    model_stubs.results[
        "rainfallMm"
    ].forecast.return_value = pd.Series(
        [-2.0, 0.0, 4.0],
        index=model_stubs.future_months,
    )

    model_stubs.results[
        "conflictEvents"
    ].forecast.return_value = pd.Series(
        [-1.0, 2.5, -3.0],
        index=model_stubs.future_months,
    )

    with caplog.at_level(
            logging.WARNING,
            logger="app.external_forecasting",
    ):
        forecasts, models = (
            external_forecasting.forecast_external_factors(
                model_stubs.request
            )
        )

    assert forecasts["rainfallMm"].tolist() == [
        0.0,
        0.0,
        4.0,
    ]

    assert forecasts["conflictEvents"].tolist() == [
        0.0,
        2.5,
        0.0,
    ]

    assert models["rainfall"].parameters[
               "clippedNegativeCount"
           ] == "1"

    assert models["conflict"].parameters[
               "clippedNegativeCount"
           ] == "2"

    assert "warnings" in (
        models["rainfall"].parameters
    )

    assert "warnings" in (
        models["conflict"].parameters
    )

    assert "rainfallMm: clipped 1" in caplog.text
    assert "conflictEvents: clipped 2" in caplog.text


@pytest.mark.parametrize("value", [0.0, -1.0])
def test_rejects_nonpositive_exchange_predictions(
        model_stubs,
        value,
):
    model_stubs.results[
        "exchangeRate"
    ].forecast.return_value.iloc[0] = value

    with pytest.raises(
            ValueError,
            match="exchangeRate.*strictly positive",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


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
def test_rejects_nonfinite_predictions(
        model_stubs,
        column,
        value,
):
    model_stubs.results[
        column
    ].forecast.return_value.iloc[0] = value

    with pytest.raises(
            ValueError,
            match=f"{column}.*nonfinite predictions",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


@pytest.mark.parametrize(
    "column",
    [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ],
)
def test_reports_model_fitting_failures(
        model_stubs,
        column,
):
    model_stubs.models[
        column
    ].fit.side_effect = RuntimeError(
        "test fitting failure"
    )

    with pytest.raises(
            ValueError,
            match=f"{column}.*test fitting failure",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


@pytest.mark.parametrize(
    "column",
    [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ],
)
def test_rejects_nonconverged_fits(
        model_stubs,
        column,
):
    model_stubs.results[
        column
    ].mle_retvals["converged"] = False

    with pytest.raises(
            ValueError,
            match=f"{column}.*did not converge",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_rejects_nonfinite_fitted_parameters(
        model_stubs,
):
    model_stubs.results[
        "rainfallMm"
    ].params = np.array([np.nan])

    with pytest.raises(
            ValueError,
            match="rainfallMm.*nonfinite parameters",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_rejects_nonfinite_likelihood(model_stubs):
    model_stubs.results[
        "rainfallMm"
    ].llf = -np.inf

    with pytest.raises(
            ValueError,
            match="rainfallMm.*nonfinite likelihood",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_reports_forecast_failure(model_stubs):
    model_stubs.results[
        "rainfallMm"
    ].forecast.side_effect = RuntimeError(
        "test forecast failure"
    )

    with pytest.raises(
            ValueError,
            match="rainfallMm.*test forecast failure",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_rejects_wrong_forecast_length(model_stubs):
    model_stubs.results[
        "rainfallMm"
    ].forecast.return_value = pd.Series(
        [10.0, 20.0],
        index=model_stubs.future_months[:2],
    )

    with pytest.raises(
            ValueError,
            match="rainfallMm.*unexpected forecast length",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_rejects_misaligned_forecast_dates(
        model_stubs,
):
    wrong_months = pd.date_range(
        start=model_stubs.future_months[1],
        periods=3,
        freq="MS",
        name="month",
    )

    model_stubs.results[
        "rainfallMm"
    ].forecast.return_value = pd.Series(
        [10.0, 20.0, 30.0],
        index=wrong_months,
    )

    with pytest.raises(
            ValueError,
            match="rainfallMm.*forecast dates",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )


def test_rejects_undated_forecasts(model_stubs):
    model_stubs.results[
        "rainfallMm"
    ].forecast.return_value = np.array(
        [10.0, 20.0, 30.0]
    )

    with pytest.raises(
            ValueError,
            match="rainfallMm.*dated forecast series",
    ):
        external_forecasting.forecast_external_factors(
            model_stubs.request
        )

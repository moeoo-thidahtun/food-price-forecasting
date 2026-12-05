"""Tests for the optional reusable external forecast bundle."""

from copy import deepcopy
from decimal import Decimal
from unittest.mock import Mock
from uuid import uuid4

import pandas as pd
import pytest
import simplejson
from pydantic import ValidationError

import app.forecast_service as forecast_service
from app.models import (
    ForecastPreparationRequest,
    ForecastResponse,
    ForecastRunStatus,
)
from app.wire import dumps


@pytest.fixture
def reuse_data(prepared, forecast_stubs):
    """Synthetic contract predictions; no statistical models run here."""
    data = deepcopy(prepared)

    data["reusableExternalForecast"] = {
        "forecasts": [
            {
                "month": month,
                "rainfallMm": Decimal(
                    "12.12345678901234567890123456789"
                ),
                "conflictEvents": Decimal(
                    "2.12345678901234567890123456789"
                ),
                "exchangeRate": Decimal(
                    "2000.98765432109876543210987654321"
                ),
            }
            for month in prepared["forecastMonths"]
        ],
        "models": {
            name: model.model_dump(mode="python")
            for name, model in forecast_stubs.external_models.items()
        },
    }

    # Confirm that additional existing metadata is preserved.
    data["reusableExternalForecast"]["models"]["rainfall"][
        "parameters"
    ]["warnings"] = "Original external model warning"

    return data


def test_existing_request_roundtrip_is_unchanged(
        prepared,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(prepared)

    assert request.reusableExternalForecast is None

    decoded = simplejson.loads(
        dumps(request),
        use_decimal=True,
    )

    assert decoded == prepared
    assert "reusableExternalForecast" not in decoded
    assert decoded["history"][12]["foodPrice"] is None

    response = forecast_service.generate_forecast(request)

    assert response.status == ForecastRunStatus.SUCCESS
    forecast_stubs.external_call.assert_called_once_with(request)
    forecast_stubs.food_call.assert_called_once_with(
        request,
        forecast_stubs.external_forecasts,
    )


def test_explicit_null_bundle_uses_normal_forecasting(
        prepared,
        forecast_stubs,
):
    prepared["reusableExternalForecast"] = None
    request = ForecastPreparationRequest.model_validate(prepared)

    response = forecast_service.generate_forecast(request)

    assert response.status == ForecastRunStatus.SUCCESS
    forecast_stubs.external_call.assert_called_once_with(request)
    forecast_stubs.food_call.assert_called_once()


def test_reuse_skips_external_fitting_and_preserves_values(
        reuse_data,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(reuse_data)
    original_request = dumps(request)

    response = forecast_service.generate_forecast(request)

    assert response.status == ForecastRunStatus.SUCCESS
    assert response.errorMessage is None

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_called_once()

    received_request, received_frame = (
        forecast_stubs.food_call.call_args.args
    )

    assert received_request is request

    expected_months = pd.DatetimeIndex(
        request.forecastMonths,
        freq="MS",
        name="month",
    )

    assert received_frame.index.equals(expected_months)
    assert list(received_frame.columns) == [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ]
    assert all(
        str(dtype) == "float64"
        for dtype in received_frame.dtypes
    )

    bundle = request.reusableExternalForecast

    for index, (actual, supplied) in enumerate(
            zip(response.forecasts, bundle.forecasts, strict=True)
    ):
        assert actual.month == supplied.month
        assert actual.rainfallMm == supplied.rainfallMm
        assert actual.conflictEvents == supplied.conflictEvents
        assert actual.exchangeRate == supplied.exchangeRate

        assert received_frame.iloc[index]["rainfallMm"] == float(
            supplied.rainfallMm
        )
        assert received_frame.iloc[index]["conflictEvents"] == float(
            supplied.conflictEvents
        )
        assert received_frame.iloc[index]["exchangeRate"] == float(
            supplied.exchangeRate
        )

    assert response.models.rainfall == bundle.models.rainfall
    assert response.models.conflict == bundle.models.conflict
    assert response.models.exchangeRate == bundle.models.exchangeRate
    assert response.models.foodPrice == forecast_stubs.food_model

    assert dumps(request) == original_request

    # Decimal-aware wire output retains all supplied precision.
    decoded_response = simplejson.loads(
        dumps(response),
        use_decimal=True,
    )

    assert decoded_response["forecasts"][0]["exchangeRate"] == (
        reuse_data["reusableExternalForecast"]["forecasts"][0][
            "exchangeRate"
        ]
    )

    assert (
            ForecastResponse.model_validate(decoded_response)
            == response
    )

    decoded_request = simplejson.loads(
        dumps(request),
        use_decimal=True,
    )

    assert (
            ForecastPreparationRequest.model_validate(decoded_request)
            == request
    )


@pytest.mark.parametrize(
    "field,value",
    [
        ("rainfallMm", Decimal("-1")),
        ("conflictEvents", Decimal("-1")),
        ("exchangeRate", Decimal("0")),
        ("exchangeRate", Decimal("-1")),
        ("rainfallMm", Decimal("NaN")),
        ("conflictEvents", Decimal("Infinity")),
        ("exchangeRate", Decimal("-Infinity")),
        ("rainfallMm", "12.5"),
        ("conflictEvents", True),
    ],
)
def test_rejects_invalid_prediction_values(
        reuse_data,
        forecast_stubs,
        field,
        value,
):
    reuse_data["reusableExternalForecast"]["forecasts"][0][field] = (
        value
    )

    with pytest.raises(ValidationError):
        ForecastPreparationRequest.model_validate(reuse_data)

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


@pytest.mark.parametrize(
    "problem",
    [
        "too_few",
        "too_many",
        "reverse",
        "duplicate",
        "wrong_month",
        "missing_value",
        "missing_model",
        "blank_model_name",
        "empty_parameters",
        "blank_parameter",
        "numeric_parameter",
        "unexpected_field",
    ],
)
def test_rejects_invalid_bundle_structure(
        reuse_data,
        forecast_stubs,
        problem,
):
    bundle = reuse_data["reusableExternalForecast"]
    rows = bundle["forecasts"]
    rainfall_model = bundle["models"]["rainfall"]

    if problem == "too_few":
        rows.pop()
    elif problem == "too_many":
        rows.append(deepcopy(rows[-1]))
    elif problem == "reverse":
        rows.reverse()
    elif problem == "duplicate":
        rows[1]["month"] = rows[0]["month"]
    elif problem == "wrong_month":
        rows[0]["month"] = reuse_data["forecastOrigin"]
    elif problem == "missing_value":
        del rows[0]["exchangeRate"]
    elif problem == "missing_model":
        del bundle["models"]["conflict"]
    elif problem == "blank_model_name":
        rainfall_model["modelName"] = " "
    elif problem == "empty_parameters":
        rainfall_model["parameters"] = {}
    elif problem == "blank_parameter":
        rainfall_model["parameters"]["order"] = " "
    elif problem == "numeric_parameter":
        rainfall_model["parameters"]["order"] = 1
    elif problem == "unexpected_field":
        rows[0]["foodPrice"] = Decimal("1000")

    with pytest.raises(ValidationError):
        ForecastPreparationRequest.model_validate(reuse_data)

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


def test_accepts_zero_rainfall_and_fractional_conflict(
        reuse_data,
):
    row = reuse_data["reusableExternalForecast"]["forecasts"][0]
    row["rainfallMm"] = Decimal("0")
    row["conflictEvents"] = Decimal("0.25")

    request = ForecastPreparationRequest.model_validate(reuse_data)

    supplied = request.reusableExternalForecast.forecasts[0]

    assert supplied.rainfallMm == Decimal("0")
    assert supplied.conflictEvents == Decimal("0.25")


def test_food_failure_returns_no_partial_results(
        reuse_data,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(reuse_data)

    forecast_stubs.food_call.side_effect = RuntimeError(
        "Controlled ARIMAX failure"
    )

    response = forecast_service.generate_forecast(request)

    assert response.status == ForecastRunStatus.FAILED
    assert response.forecasts == []
    assert response.models is None
    assert "Food-price forecasting failed" in response.errorMessage
    assert "Controlled ARIMAX failure" not in response.errorMessage

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_called_once()


def test_post_reuses_external_predictions(
        client,
        reuse_data,
        forecast_stubs,
):
    http_response = client.post(
        "/api/v1/forecasts/generate",
        content=dumps(reuse_data),
        headers={"Content-Type": "application/json"},
    )

    assert http_response.status_code == 200

    data = simplejson.loads(
        http_response.text,
        use_decimal=True,
    )
    response = ForecastResponse.model_validate(data)

    assert response.status == ForecastRunStatus.SUCCESS
    assert response.forecasts[0].exchangeRate == (
        reuse_data["reusableExternalForecast"]["forecasts"][0][
            "exchangeRate"
        ]
    )

    assert data["models"]["rainfall"] == (
        reuse_data["reusableExternalForecast"]["models"]["rainfall"]
    )

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_called_once()


def test_invalid_bundle_post_returns_422(
        client,
        reuse_data,
        forecast_stubs,
):
    reuse_data["reusableExternalForecast"]["forecasts"].reverse()

    http_response = client.post(
        "/api/v1/forecasts/generate",
        content=dumps(reuse_data),
        headers={"Content-Type": "application/json"},
    )

    assert http_response.status_code == 422
    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


def test_request_schema_includes_optional_bundle():
    schema = ForecastPreparationRequest.model_json_schema()

    assert "reusableExternalForecast" in schema["properties"]
    assert "reusableExternalForecast" not in schema["required"]

    bundle_schema = schema["$defs"]["ReusableExternalForecast"]
    forecasts = bundle_schema["properties"]["forecasts"]

    assert forecasts["minItems"] == 3
    assert forecasts["maxItems"] == 3

    prediction_fields = schema["$defs"][
        "ExternalFactorPrediction"
    ]["properties"]

    assert prediction_fields["rainfallMm"]["minimum"] == 0
    assert prediction_fields["conflictEvents"]["minimum"] == 0
    assert prediction_fields["exchangeRate"]["exclusiveMinimum"] == 0

    assert "reusableExternalForecast" not in (
        ForecastResponse.model_json_schema()["properties"]
    )


def test_actual_models_support_reuse(prepared, monkeypatch):
    """Fit actual models, then reuse their actual external predictions."""
    external_spy = Mock(
        wraps=forecast_service.forecast_external_factors
    )
    food_spy = Mock(
        wraps=forecast_service.forecast_food_prices
    )

    monkeypatch.setattr(
        forecast_service,
        "forecast_external_factors",
        external_spy,
    )
    monkeypatch.setattr(
        forecast_service,
        "forecast_food_prices",
        food_spy,
    )

    first_request = ForecastPreparationRequest.model_validate(prepared)
    first_response = forecast_service.generate_forecast(first_request)

    assert first_response.status == ForecastRunStatus.SUCCESS, (
        first_response.errorMessage
    )

    reuse_request_data = deepcopy(prepared)
    reuse_request_data["requestId"] = str(uuid4())
    reuse_request_data["reusableExternalForecast"] = {
        "forecasts": [
            {
                "month": row.month,
                "rainfallMm": row.rainfallMm,
                "conflictEvents": row.conflictEvents,
                "exchangeRate": row.exchangeRate,
            }
            for row in first_response.forecasts
        ],
        "models": {
            name: getattr(first_response.models, name).model_dump(
                mode="python"
            )
            for name in ("rainfall", "conflict", "exchangeRate")
        },
    }

    second_request = ForecastPreparationRequest.model_validate(
        reuse_request_data
    )
    second_response = forecast_service.generate_forecast(second_request)

    assert second_response.status == ForecastRunStatus.SUCCESS, (
        second_response.errorMessage
    )

    # First operation fits external models; the second operation skips them.
    assert external_spy.call_count == 1
    assert food_spy.call_count == 2

    assert [
               row.month for row in second_response.forecasts
           ] == second_request.forecastMonths

    for original, reused in zip(
            first_response.forecasts,
            second_response.forecasts,
            strict=True,
    ):
        assert reused.rainfallMm == original.rainfallMm
        assert reused.conflictEvents == original.conflictEvents
        assert reused.exchangeRate == original.exchangeRate
        assert reused.foodPrice.is_finite()
        assert reused.foodPrice > 0

    assert second_response.models.rainfall == (
        first_response.models.rainfall
    )
    assert second_response.models.conflict == (
        first_response.models.conflict
    )
    assert second_response.models.exchangeRate == (
        first_response.models.exchangeRate
    )

from decimal import Decimal

import pytest
import simplejson

from app.forecast_service import generate_forecast
from app.models import (
    ForecastPreparationRequest,
    ForecastResponse,
    ForecastRunStatus,
)
from app.wire import dumps

def test_actual_end_to_end_forecasting(prepared):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    original_request = dumps(request)

    response = generate_forecast(request)

    assert response.status == ForecastRunStatus.SUCCESS, (
        response.errorMessage
    )

    assert response.requestId == request.requestId
    assert response.forecastOrigin == request.forecastOrigin
    assert response.horizon == 3
    assert len(response.forecasts) == 3

    assert [
               row.month for row in response.forecasts
           ] == request.forecastMonths

    values = [
        value
        for row in response.forecasts
        for value in (
            row.foodPrice,
            row.rainfallMm,
            row.conflictEvents,
            row.exchangeRate,
        )
    ]

    assert len(values) == 12
    assert all(value.is_finite() for value in values)

    for row in response.forecasts:
        assert row.foodPrice > 0
        assert row.exchangeRate > 0
        assert row.rainfallMm >= 0
        assert row.conflictEvents >= 0

    assert response.models is not None
    assert response.models.foodPrice.modelName == "ARIMAX"
    assert response.models.rainfall.modelName == "SARIMA"
    assert response.models.conflict.modelName == "ARIMA"
    assert response.models.exchangeRate.modelName == "ARIMA"

    assert response.errorMessage is None
    assert response.generatedAt.tzinfo is not None

    assert dumps(request) == original_request

    # The serialized result remains valid under the response contract.
    decoded = simplejson.loads(
        dumps(response),
        use_decimal=True,
    )

    assert (
            ForecastResponse.model_validate(decoded)
            == response
    )


def test_orchestrates_once_in_the_correct_order(
        prepared,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    calls = []

    def external_stage(received_request):
        calls.append("external")

        assert received_request is request

        return (
            forecast_stubs.external_forecasts,
            forecast_stubs.external_models,
        )

    def food_stage(received_request, received_external):
        calls.append("foodPrice")

        assert received_request is request

        assert received_external is (
            forecast_stubs.external_forecasts
        )

        return (
            forecast_stubs.food_forecasts,
            forecast_stubs.food_model,
        )

    forecast_stubs.external_call.side_effect = external_stage
    forecast_stubs.food_call.side_effect = food_stage

    response = generate_forecast(request)

    assert calls == ["external", "foodPrice"]

    forecast_stubs.external_call.assert_called_once()
    forecast_stubs.food_call.assert_called_once()

    assert response.status == ForecastRunStatus.SUCCESS

    for field in (
            "requestId",
            "contractVersion",
            "regionId",
            "foodId",
            "unit",
            "currency",
            "forecastOrigin",
            "horizon",
    ):
        assert getattr(response, field) == getattr(
            request,
            field,
        )

    assert response.models.foodPrice == (
        forecast_stubs.food_model
    )

    assert response.models.rainfall == (
        forecast_stubs.external_models["rainfall"]
    )

    assert response.models.conflict == (
        forecast_stubs.external_models["conflict"]
    )

    assert response.models.exchangeRate == (
        forecast_stubs.external_models["exchangeRate"]
    )

    assert len(response.forecasts) == 3

    for index, row in enumerate(response.forecasts):
        assert row.month == request.forecastMonths[index]

        assert row.foodPrice == Decimal(
            str(forecast_stubs.food_forecasts.iloc[index])
        )

        for field in (
                "rainfallMm",
                "conflictEvents",
                "exchangeRate",
        ):
            expected = Decimal(
                str(
                    forecast_stubs.external_forecasts.iloc[
                        index
                    ][field]
                )
            )

            assert getattr(row, field) == expected

    assert response.errorMessage is None


def test_external_failure_stops_the_pipeline(
        prepared,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    forecast_stubs.external_call.side_effect = ValueError(
        "Internal external-model failure details"
    )

    response = generate_forecast(request)

    forecast_stubs.external_call.assert_called_once()
    forecast_stubs.food_call.assert_not_called()

    assert response.status == ForecastRunStatus.FAILED
    assert response.requestId == request.requestId
    assert response.forecastOrigin == request.forecastOrigin

    assert response.forecasts == []
    assert response.models is None

    assert response.errorMessage == (
        "External-factor forecasting failed. "
        "See service logs for details."
    )

    assert "Internal external-model" not in (
        response.errorMessage
    )


def test_food_failure_returns_no_partial_results(
        prepared,
        forecast_stubs,
):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    forecast_stubs.food_call.side_effect = RuntimeError(
        "Internal food-model failure details"
    )

    response = generate_forecast(request)

    forecast_stubs.external_call.assert_called_once()
    forecast_stubs.food_call.assert_called_once()

    assert response.status == ForecastRunStatus.FAILED
    assert response.requestId == request.requestId

    assert response.forecasts == []
    assert response.models is None

    assert response.errorMessage == (
        "Food-price forecasting failed. "
        "See service logs for details."
    )


@pytest.mark.parametrize(
    "problem",
    ["invalid_prediction", "missing_model_metadata"],
)
def test_response_construction_failure_returns_no_partial_results(
        prepared,
        forecast_stubs,
        problem,
):
    request = ForecastPreparationRequest.model_validate(
        prepared
    )

    if problem == "invalid_prediction":
        forecast_stubs.food_forecasts.iloc[0] = 0.0
    else:
        del forecast_stubs.external_models["rainfall"]

    response = generate_forecast(request)

    assert response.status == ForecastRunStatus.FAILED
    assert response.requestId == request.requestId

    assert response.forecasts == []
    assert response.models is None

    assert response.errorMessage == (
        "Forecast response construction failed. "
        "See service logs for details."
    )

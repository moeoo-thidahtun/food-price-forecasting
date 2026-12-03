from decimal import Decimal

import pytest
import simplejson

from app.models import (
    ForecastResponse,
    ForecastRunStatus,
)
from app.wire import dumps

PATH = "/api/v1/forecasts/generate"

def post(client, value):
    return client.post(
        PATH,
        content=dumps(value),
        headers={"Content-Type": "application/json"},
    )

def test_health(client):
    response = client.get("/health")

    assert response.status_code == 200

    assert response.json() == {
        "status": "ok",
        "service": "forecasting-service",
    }


def test_actual_post_runs_all_four_models(
        client,
        prepared_text,
        prepared,
):
    response = client.post(
        PATH,
        content=prepared_text,
        headers={"Content-Type": "application/json"},
    )

    assert response.status_code == 200

    data = simplejson.loads(
        response.text,
        use_decimal=True,
    )

    assert data["status"] == "SUCCESS", (
        data.get("errorMessage")
    )

    result = ForecastResponse.model_validate(data)

    assert result.status == ForecastRunStatus.SUCCESS
    assert str(result.requestId) == prepared["requestId"]

    assert [
               row.month.isoformat()
               for row in result.forecasts
           ] == prepared["forecastMonths"]

    assert len(result.forecasts) == 3
    assert result.models is not None

    assert result.models.foodPrice.modelName == "ARIMAX"
    assert result.models.rainfall.modelName == "SARIMA"
    assert result.models.conflict.modelName == "ARIMA"
    assert result.models.exchangeRate.modelName == "ARIMA"

    assert result.errorMessage is None


def test_success_response_preserves_numeric_json(
        client,
        prepared_text,
        prepared,
        forecast_stubs,
):
    response = client.post(
        PATH,
        content=prepared_text,
        headers={"Content-Type": "application/json"},
    )

    assert response.status_code == 200

    data = simplejson.loads(
        response.text,
        use_decimal=True,
    )

    result = ForecastResponse.model_validate(data)

    assert result.status == ForecastRunStatus.SUCCESS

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
        assert data[field] == prepared[field]

    assert [
               row["month"] for row in data["forecasts"]
           ] == prepared["forecastMonths"]

    values = [
        row[field]
        for row in data["forecasts"]
        for field in (
            "foodPrice",
            "rainfallMm",
            "conflictEvents",
            "exchangeRate",
        )
    ]

    assert len(values) == 12

    assert all(
        isinstance(value, (int, Decimal))
        and not isinstance(value, bool)
        for value in values
    )

    assert data["forecasts"][0]["foodPrice"] == Decimal(
        str(forecast_stubs.food_forecasts.iloc[0])
    )

    assert set(data["models"]) == {
        "foodPrice",
        "rainfall",
        "conflict",
        "exchangeRate",
    }

    assert data["generatedAt"].endswith("Z")
    assert data["errorMessage"] is None

    forecast_stubs.external_call.assert_called_once()
    forecast_stubs.food_call.assert_called_once()

    assert (
            forecast_stubs.food_call.call_args.args[1]
            is forecast_stubs.external_forecasts
    )


def test_endpoint_receives_unrounded_decimals(
        client,
        prepared_text,
        forecast_stubs,
):
    response = client.post(
        PATH,
        content=prepared_text,
        headers={"Content-Type": "application/json"},
    )

    assert response.status_code == 200

    received_request = (
        forecast_stubs.external_call.call_args.args[0]
    )

    assert received_request.history[0].exchangeRate == (
        Decimal("2000.12345678901234567890123456789")
    )


@pytest.mark.parametrize(
    "stage",
    ["external", "foodPrice"],
)
def test_model_failure_returns_http_200_and_failed_contract(
        client,
        prepared_text,
        prepared,
        forecast_stubs,
        stage,
):
    if stage == "external":
        forecast_stubs.external_call.side_effect = RuntimeError(
            "Private external-model exception details"
        )
        expected_message = (
            "External-factor forecasting failed. "
            "See service logs for details."
        )
    else:
        forecast_stubs.food_call.side_effect = RuntimeError(
            "Private food-model exception details"
        )
        expected_message = (
            "Food-price forecasting failed. "
            "See service logs for details."
        )

    response = client.post(
        PATH,
        content=prepared_text,
        headers={"Content-Type": "application/json"},
    )

    assert response.status_code == 200

    data = response.json()
    result = ForecastResponse.model_validate(data)

    assert result.status == ForecastRunStatus.FAILED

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
        assert data[field] == prepared[field]

    assert data["forecasts"] == []
    assert data["models"] is None
    assert data["errorMessage"] == expected_message

    assert "Private" not in response.text
    assert "Traceback" not in response.text

    forecast_stubs.external_call.assert_called_once()

    if stage == "external":
        forecast_stubs.food_call.assert_not_called()
    else:
        forecast_stubs.food_call.assert_called_once()


@pytest.mark.parametrize(
    "field,value",
    [
        ("contractVersion", "2.0"),
        ("regionId", 0),
        ("foodId", True),
        ("currency", "USD"),
        ("horizon", 6),
        ("unit", " "),
        ("preparedAt", "2026-11-22T20:00:00"),
        ("forecastOrigin", "2026-10-02"),
    ],
)
def test_invalid_top_level_contract_is_422(
        client,
        prepared,
        forecast_stubs,
        field,
        value,
):
    prepared[field] = value

    assert post(client, prepared).status_code == 422

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


@pytest.mark.parametrize(
    "value",
    [-1, None, "10", True],
)
def test_invalid_external_measurement_is_422(
        client,
        prepared,
        forecast_stubs,
        value,
):
    prepared["history"][0]["rainfallMm"] = value

    assert post(client, prepared).status_code == 422

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


def test_missing_required_nullable_target_is_422(
        client,
        prepared,
        forecast_stubs,
):
    del prepared["history"][12]["foodPrice"]

    assert post(client, prepared).status_code == 422

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


def test_unknown_fields_are_422(
        client,
        prepared,
        forecast_stubs,
):
    prepared["history"][0]["unexpected"] = 1

    assert post(client, prepared).status_code == 422

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()

@pytest.mark.parametrize(
    "body",
    [
        "{",
        "null",
        "[]",
        "",
        '{"rainfallMm":NaN}',
    ],
)
def test_malformed_or_wrong_body_is_422(
        client,
        forecast_stubs,
        body,
):
    response = client.post(
        PATH,
        content=body,
        headers={"Content-Type": "application/json"},
    )

    assert response.status_code == 422

    forecast_stubs.external_call.assert_not_called()
    forecast_stubs.food_call.assert_not_called()


def test_openapi_documents_the_activated_endpoint(client):
    schema = client.get("/openapi.json").json()

    operation = schema["paths"][PATH]["post"]

    request_schema = operation["requestBody"][
        "content"
    ]["application/json"]["schema"]

    assert request_schema["$ref"].endswith(
        "/ForecastPreparationRequest"
    )

    responses = operation["responses"]

    assert "200" in responses
    assert "422" in responses
    assert "501" not in responses

    response_schema = responses["200"][
        "content"
    ]["application/json"]["schema"]

    assert response_schema["$ref"].endswith(
        "/ForecastResponse"
    )

    history_properties = schema["components"]["schemas"][
        "ForecastHistoryMonth"
    ]["properties"]

    assert history_properties["exchangeRate"]["type"] == (
        "number"
    )

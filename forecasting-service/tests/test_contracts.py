from copy import deepcopy
from decimal import Decimal

import pytest
import simplejson
from pydantic import ValidationError

from app.main import app
from app.models import (
    ForecastModelDetails,
    ForecastModelInformation,
    ForecastMonthPrediction,
    ForecastPreparationRequest,
    ForecastResponse,
    ForecastRunStatus,
)
from app.wire import dumps
from conftest import FIXTURES


@pytest.fixture
def successful_response_data(prepared):
    """Synthetic contract data only; no forecasting model is executed."""
    return {
        "requestId": prepared["requestId"],
        "contractVersion": prepared["contractVersion"],
        "regionId": prepared["regionId"],
        "foodId": prepared["foodId"],
        "unit": prepared["unit"],
        "currency": prepared["currency"],
        "forecastOrigin": prepared["forecastOrigin"],
        "horizon": prepared["horizon"],
        "status": "SUCCESS",
        "generatedAt": prepared["preparedAt"],
        "forecasts": [
            {
                "month": month,
                "foodPrice": Decimal("1100.25"),
                "rainfallMm": Decimal("0"),
                "conflictEvents": Decimal("2.5"),
                "exchangeRate": Decimal("2000.5"),
            }
            for month in prepared["forecastMonths"]
        ],
        "models": {
            name: {
                "modelName": "Contract test only",
                "parameters": {"purpose": "validation only"},
            }
            for name in (
                "foodPrice",
                "rainfall",
                "conflict",
                "exchangeRate",
            )
        },
        "errorMessage": None,
    }


@pytest.fixture
def failed_response_data():
    return simplejson.loads(
        (FIXTURES / "java-failed-response.json").read_text(
            encoding="utf-8"
        ),
        use_decimal=True,
    )


def test_actual_step2_request_and_numeric_roundtrip(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)

    assert request.contractVersion == "1.0"
    assert len(request.history) == 37
    assert request.diagnostics.observedFoodPriceCount == 36

    assert request.history[12].foodPrice is None
    assert request.history[12].conflictEvents == Decimal("2.5")

    assert request.history[0].exchangeRate == Decimal(
        "2000.12345678901234567890123456789"
    )

    decoded = simplejson.loads(
        dumps(request),
        use_decimal=True,
    )

    assert decoded == prepared
    assert isinstance(
        decoded["history"][0]["exchangeRate"],
        Decimal,
    )
    assert decoded["history"][12]["foodPrice"] is None


@pytest.mark.parametrize(
    "mutation",
    [
        "reverse",
        "duplicate",
        "skip_month",
        "wrong_forecast_month",
        "wrong_end",
        "wrong_count",
        "wrong_gap",
        "wrong_factor_count",
        "missing_origin_price",
        "short_history",
        "zero_price",
        "zero_exchange_rate",
    ],
)
def test_inconsistent_prepared_request_is_rejected(
        prepared,
        mutation,
):
    if mutation == "reverse":
        prepared["history"].reverse()

    elif mutation == "duplicate":
        prepared["history"][1]["month"] = (
            prepared["history"][0]["month"]
        )

    elif mutation == "skip_month":
        prepared["history"].pop(12)

    elif mutation == "wrong_forecast_month":
        prepared["forecastMonths"][0] = "2026-10-01"

    elif mutation == "wrong_end":
        prepared["diagnostics"]["trainingEndMonth"] = (
            "2026-09-01"
        )

    elif mutation == "wrong_count":
        prepared["diagnostics"]["observedFoodPriceCount"] = 37

    elif mutation == "wrong_gap":
        prepared["diagnostics"]["longestConsecutiveMissingGap"] = 0

    elif mutation == "wrong_factor_count":
        prepared["diagnostics"]["rainfall"]["imputedCount"] = 2

    elif mutation == "missing_origin_price":
        prepared["history"][-1]["foodPrice"] = None

    elif mutation == "short_history":
        prepared["history"] = prepared["history"][:35]

    elif mutation == "zero_price":
        prepared["history"][0]["foodPrice"] = 0

    else:
        prepared["history"][0]["exchangeRate"] = 0

    with pytest.raises(ValidationError):
        ForecastPreparationRequest.model_validate(prepared)


def test_java_failed_response_compatibility(failed_response_data):
    response = ForecastResponse.model_validate(
        failed_response_data
    )

    assert response.status == ForecastRunStatus.FAILED
    assert response.forecasts == []
    assert response.models is None
    assert response.errorMessage

    assert simplejson.loads(
        dumps(response),
        use_decimal=True,
    ) == failed_response_data


def test_response_fields_preserve_java_json_structure():
    assert set(ForecastResponse.model_fields) == {
        "requestId",
        "contractVersion",
        "regionId",
        "foodId",
        "unit",
        "currency",
        "forecastOrigin",
        "horizon",
        "status",
        "generatedAt",
        "forecasts",
        "models",
        "errorMessage",
    }

    assert set(ForecastModelInformation.model_fields) == {
        "foodPrice",
        "rainfall",
        "conflict",
        "exchangeRate",
    }

    assert set(ForecastModelDetails.model_fields) == {
        "modelName",
        "parameters",
    }

    assert set(ForecastMonthPrediction.model_fields) == {
        "month",
        "foodPrice",
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    }

    assert {
               status.value for status in ForecastRunStatus
           } == {"SUCCESS", "FAILED"}


def test_model_parameters_are_textual():
    model = ForecastModelDetails(
        modelName="Contract test only",
        parameters={"order": "(1,1,1)"},
    )

    assert model.parameters["order"] == "(1,1,1)"

    with pytest.raises(ValidationError):
        ForecastModelDetails(
            modelName="Contract test only",
            parameters={"order": 1},
        )


def test_successful_response_is_valid(
        successful_response_data,
        prepared,
):
    response = ForecastResponse.model_validate(
        successful_response_data
    )

    assert response.status == ForecastRunStatus.SUCCESS

    assert [
               prediction.month.isoformat()
               for prediction in response.forecasts
           ] == prepared["forecastMonths"]

    assert response.models is not None
    assert response.errorMessage is None

    decoded = simplejson.loads(
        dumps(response),
        use_decimal=True,
    )

    assert decoded == successful_response_data
    assert isinstance(
        decoded["forecasts"][0]["foodPrice"],
        Decimal,
    )


@pytest.mark.parametrize("status", ["PREPARED", "RUNNING"])
def test_spring_lifecycle_status_is_rejected(
        successful_response_data,
        status,
):
    successful_response_data["status"] = status

    with pytest.raises(ValidationError):
        ForecastResponse.model_validate(
            successful_response_data
        )


@pytest.mark.parametrize(
    "mutation",
    [
        "two_months",
        "four_months",
        "reverse",
        "wrong_month",
        "models_missing",
        "one_model_missing",
        "error_message",
    ],
)
def test_invalid_success_structure_is_rejected(
        successful_response_data,
        mutation,
):
    data = successful_response_data

    if mutation == "two_months":
        data["forecasts"].pop()

    elif mutation == "four_months":
        data["forecasts"].append(
            deepcopy(data["forecasts"][-1])
        )

    elif mutation == "reverse":
        data["forecasts"].reverse()

    elif mutation == "wrong_month":
        data["forecasts"][0]["month"] = data["forecastOrigin"]

    elif mutation == "models_missing":
        data["models"] = None

    elif mutation == "one_model_missing":
        del data["models"]["rainfall"]

    else:
        data["errorMessage"] = "Unexpected error"

    with pytest.raises(ValidationError):
        ForecastResponse.model_validate(data)


@pytest.mark.parametrize(
    "mutation",
    [
        "has_forecasts",
        "has_models",
        "blank_error",
        "missing_error",
    ],
)
def test_invalid_failed_structure_is_rejected(
        failed_response_data,
        successful_response_data,
        mutation,
):
    data = failed_response_data

    if mutation == "has_forecasts":
        data["forecasts"] = successful_response_data["forecasts"]

    elif mutation == "has_models":
        data["models"] = successful_response_data["models"]

    elif mutation == "blank_error":
        data["errorMessage"] = "   "

    else:
        data["errorMessage"] = None

    with pytest.raises(ValidationError):
        ForecastResponse.model_validate(data)


@pytest.mark.parametrize(
    "field,value",
    [
        ("foodPrice", Decimal("0")),
        ("foodPrice", Decimal("-1")),
        ("exchangeRate", Decimal("0")),
        ("exchangeRate", Decimal("-1")),
        ("rainfallMm", Decimal("-1")),
        ("conflictEvents", Decimal("-1")),
    ],
)
def test_invalid_prediction_bounds_are_rejected(
        successful_response_data,
        field,
        value,
):
    successful_response_data["forecasts"][0][field] = value

    with pytest.raises(ValidationError):
        ForecastResponse.model_validate(
            successful_response_data
        )


@pytest.mark.parametrize(
    "field",
    [
        "foodPrice",
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ],
)
@pytest.mark.parametrize(
    "value",
    [
        Decimal("NaN"),
        Decimal("Infinity"),
        Decimal("-Infinity"),
    ],
)
def test_nonfinite_predictions_are_rejected(
        successful_response_data,
        field,
        value,
):
    successful_response_data["forecasts"][0][field] = value

    with pytest.raises(ValidationError):
        ForecastResponse.model_validate(
            successful_response_data
        )


def test_zero_rainfall_and_conflict_are_allowed(
        successful_response_data,
):
    successful_response_data["forecasts"][0]["rainfallMm"] = 0
    successful_response_data["forecasts"][0]["conflictEvents"] = 0

    response = ForecastResponse.model_validate(
        successful_response_data
    )

    assert response.forecasts[0].rainfallMm == 0
    assert response.forecasts[0].conflictEvents == 0

    # Another prediction retains a fractional conflict-event value.
    assert response.forecasts[1].conflictEvents == Decimal("2.5")


def test_response_schema_matches_approved_rules():
    schema = ForecastResponse.model_json_schema()
    definitions = schema["$defs"]

    assert definitions["ForecastRunStatus"]["enum"] == [
        "SUCCESS",
        "FAILED",
    ]

    prediction_fields = (
        definitions["ForecastMonthPrediction"]["properties"]
    )

    for field in ("foodPrice", "exchangeRate"):
        assert prediction_fields[field]["type"] == "number"
        assert prediction_fields[field]["exclusiveMinimum"] == 0

    for field in ("rainfallMm", "conflictEvents"):
        assert prediction_fields[field]["type"] == "number"
        assert prediction_fields[field]["minimum"] == 0

    structure = schema["allOf"][0]

    assert structure["then"]["properties"]["forecasts"] == {
        "minItems": 3,
        "maxItems": 3,
    }

    assert structure["else"]["properties"]["forecasts"] == {
        "maxItems": 0,
    }

    # OpenAPI must expose the restricted Python status enum too.
    openapi = app.openapi()

    assert openapi["components"]["schemas"][
               "ForecastRunStatus"
           ]["enum"] == ["SUCCESS", "FAILED"]

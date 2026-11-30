from decimal import Decimal

import pytest
import simplejson
from pydantic import ValidationError

from app.models import (
    ForecastPreparationRequest, ForecastResponse, ForecastRunStatus,
    ForecastModelInformation, ForecastModelDetails, ForecastMonthPrediction,
)
from app.wire import dumps
from conftest import FIXTURES


def test_actual_step2_request_and_numeric_roundtrip(prepared):
    request = ForecastPreparationRequest.model_validate(prepared)
    assert request.contractVersion == "1.0"
    assert len(request.history) == 37
    assert request.diagnostics.observedFoodPriceCount == 36
    assert request.history[12].foodPrice is None
    assert request.history[12].conflictEvents == Decimal("2.5")
    assert request.history[0].exchangeRate == Decimal("2000.12345678901234567890123456789")
    decoded = simplejson.loads(dumps(request), use_decimal=True)
    assert decoded == prepared
    assert isinstance(decoded["history"][0]["exchangeRate"], Decimal)
    assert decoded["history"][12]["foodPrice"] is None


@pytest.mark.parametrize("mutation", [
    "reverse", "duplicate", "skip_month", "wrong_forecast_month", "wrong_end",
    "wrong_count", "wrong_gap", "wrong_factor_count", "missing_origin_price",
    "short_history", "zero_price", "zero_exchange_rate",
])
def test_inconsistent_prepared_request_is_rejected(prepared, mutation):
    if mutation == "reverse":
        prepared["history"].reverse()
    elif mutation == "duplicate":
        prepared["history"][1]["month"] = prepared["history"][0]["month"]
    elif mutation == "skip_month":
        prepared["history"].pop(12)
    elif mutation == "wrong_forecast_month":
        prepared["forecastMonths"][0] = "2026-10-01"
    elif mutation == "wrong_end":
        prepared["diagnostics"]["trainingEndMonth"] = "2026-09-01"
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


def test_java_failed_response_compatibility():
    data = simplejson.loads((FIXTURES / "java-failed-response.json").read_text(), use_decimal=True)
    response = ForecastResponse.model_validate(data)
    assert response.status == ForecastRunStatus.FAILED
    assert response.forecasts == []
    assert response.models is None
    assert response.errorMessage
    assert simplejson.loads(dumps(response), use_decimal=True) == data


def test_response_fields_and_enum_match_java_dtos():
    assert set(ForecastResponse.model_fields) == {
        "requestId", "contractVersion", "regionId", "foodId", "unit", "currency",
        "forecastOrigin", "horizon", "status", "generatedAt", "forecasts", "models", "errorMessage",
    }
    assert {value.value for value in ForecastRunStatus} == {"PREPARED", "RUNNING", "SUCCESS", "FAILED"}
    assert set(ForecastModelInformation.model_fields) == {"foodPrice", "rainfall", "conflict", "exchangeRate"}
    assert set(ForecastModelDetails.model_fields) == {"modelName", "parameters"}
    assert set(ForecastMonthPrediction.model_fields) == {
        "month", "foodPrice", "rainfallMm", "conflictEvents", "exchangeRate",
    }


def test_model_parameters_are_textual():
    model = ForecastModelDetails(modelName="Contract test only", parameters={"order": "(1,1,1)"})
    assert model.parameters["order"] == "(1,1,1)"
    with pytest.raises(ValidationError):
        ForecastModelDetails(modelName="Contract test only", parameters={"order": 1})

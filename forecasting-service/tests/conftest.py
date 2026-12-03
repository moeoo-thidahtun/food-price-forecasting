from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock

import pandas as pd
import pytest
import simplejson
from fastapi.testclient import TestClient

import app.forecast_service as forecast_service
from app.main import app
from app.models import ForecastModelDetails


FIXTURES = Path(__file__).parent / "fixtures"


@pytest.fixture
def prepared_text():
    return (
            FIXTURES / "step2-prepared-request.json"
    ).read_text(encoding="utf-8")


@pytest.fixture
def prepared(prepared_text):
    return simplejson.loads(
        prepared_text,
        use_decimal=True,
    )


@pytest.fixture
def client():
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def forecast_stubs(monkeypatch, prepared):
    months = pd.DatetimeIndex(
        prepared["forecastMonths"],
        freq="MS",
        name="month",
    )

    external_forecasts = pd.DataFrame(
        {
            "rainfallMm": [0.0, 12.5, 15.0],
            "conflictEvents": [0.0, 2.5, 3.0],
            "exchangeRate": [2000.25, 2010.5, 2020.75],
        },
        index=months,
        dtype="float64",
    )

    food_forecasts = pd.Series(
        [1100.1234567890123, 1110.25, 1120.5],
        index=months,
        name="foodPrice",
        dtype="float64",
    )

    external_models = {
        "rainfall": ForecastModelDetails(
            modelName="SARIMA",
            parameters={
                "order": "(1, 0, 1)",
                "seasonalOrder": "(1, 1, 1, 12)",
            },
        ),
        "conflict": ForecastModelDetails(
            modelName="ARIMA",
            parameters={"order": "(1, 0, 1)"},
        ),
        "exchangeRate": ForecastModelDetails(
            modelName="ARIMA",
            parameters={"order": "(1, 1, 1)"},
        ),
    }

    food_model = ForecastModelDetails(
        modelName="ARIMAX",
        parameters={
            "order": "(1, 1, 1)",
            "seasonalOrder": "(0, 0, 0, 0)",
        },
    )

    external_call = Mock(
        return_value=(
            external_forecasts,
            external_models,
        )
    )

    food_call = Mock(
        return_value=(
            food_forecasts,
            food_model,
        )
    )

    monkeypatch.setattr(
        forecast_service,
        "forecast_external_factors",
        external_call,
    )

    monkeypatch.setattr(
        forecast_service,
        "forecast_food_prices",
        food_call,
    )

    return SimpleNamespace(
        external_forecasts=external_forecasts,
        food_forecasts=food_forecasts,
        external_models=external_models,
        food_model=food_model,
        external_call=external_call,
        food_call=food_call,
    )

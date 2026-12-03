"""Run the two forecasting stages and construct the response contract."""

import logging
from datetime import datetime, timezone
from decimal import Decimal

import pandas as pd

from app.external_forecasting import forecast_external_factors
from app.food_price_forecasting import forecast_food_prices
from app.models import (
    ForecastModelInformation,
    ForecastMonthPrediction,
    ForecastPreparationRequest,
    ForecastResponse,
    ForecastRunStatus,
)


logger = logging.getLogger(__name__)


def generate_forecast(
        request: ForecastPreparationRequest,
) -> ForecastResponse:
    """Process one validated request through two sequential model stages."""
    response_fields = {
        "requestId": request.requestId,
        "contractVersion": request.contractVersion,
        "regionId": request.regionId,
        "foodId": request.foodId,
        "unit": request.unit,
        "currency": request.currency,
        "forecastOrigin": request.forecastOrigin,
        "horizon": request.horizon,
    }

    stage = "External-factor forecasting"

    try:
        external_forecasts, external_models = (
            forecast_external_factors(request)
        )

        stage = "Food-price forecasting"

        food_forecasts, food_model = forecast_food_prices(
            request,
            external_forecasts,
        )

        stage = "Forecast response construction"

        predictions = []

        for month in request.forecastMonths:
            timestamp = pd.Timestamp(month)

            predictions.append(
                ForecastMonthPrediction(
                    month=month,
                    foodPrice=Decimal(
                        str(food_forecasts.loc[timestamp])
                    ),
                    rainfallMm=Decimal(
                        str(
                            external_forecasts.loc[
                                timestamp, "rainfallMm"
                            ]
                        )
                    ),
                    conflictEvents=Decimal(
                        str(
                            external_forecasts.loc[
                                timestamp, "conflictEvents"
                            ]
                        )
                    ),
                    exchangeRate=Decimal(
                        str(
                            external_forecasts.loc[
                                timestamp, "exchangeRate"
                            ]
                        )
                    ),
                )
            )

        model_information = ForecastModelInformation(
            foodPrice=food_model,
            rainfall=external_models["rainfall"],
            conflict=external_models["conflict"],
            exchangeRate=external_models["exchangeRate"],
        )

        return ForecastResponse(
            **response_fields,
            status=ForecastRunStatus.SUCCESS,
            generatedAt=datetime.now(timezone.utc),
            forecasts=predictions,
            models=model_information,
            errorMessage=None,
        )

    except Exception:
        logger.exception(
            "%s failed for request %s",
            stage,
            request.requestId,
        )

        return ForecastResponse(
            **response_fields,
            status=ForecastRunStatus.FAILED,
            generatedAt=datetime.now(timezone.utc),
            forecasts=[],
            models=None,
            errorMessage=(
                f"{stage} failed. See service logs for details."
            ),
        )

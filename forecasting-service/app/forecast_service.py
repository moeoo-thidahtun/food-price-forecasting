"""Run forecasting with generated or reusable external predictions."""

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
    """Process one validated request and return one complete response."""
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

    bundle = request.reusableExternalForecast
    stage = "External-factor forecasting"

    try:
        if bundle is None:
            external_forecasts, external_models = (
                forecast_external_factors(request)
            )
        else:
            stage = "External-factor reuse"

            forecast_months = pd.DatetimeIndex(
                request.forecastMonths,
                freq="MS",
                name="month",
            )

            # Only the ARIMAX inputs are converted to float64.
            external_forecasts = pd.DataFrame(
                [
                    {
                        "rainfallMm": row.rainfallMm,
                        "conflictEvents": row.conflictEvents,
                        "exchangeRate": row.exchangeRate,
                    }
                    for row in bundle.forecasts
                ],
                index=forecast_months,
                dtype="float64",
            )

            external_models = {
                "rainfall": bundle.models.rainfall,
                "conflict": bundle.models.conflict,
                "exchangeRate": bundle.models.exchangeRate,
            }

        stage = "Food-price forecasting"

        # This function retains its existing numeric and alignment checks.
        food_forecasts, food_model = forecast_food_prices(
            request,
            external_forecasts,
        )

        stage = "Forecast response construction"
        predictions = []

        for index, month in enumerate(request.forecastMonths):
            timestamp = pd.Timestamp(month)

            if bundle is None:
                rainfall = Decimal(
                    str(external_forecasts.loc[timestamp, "rainfallMm"])
                )
                conflict = Decimal(
                    str(external_forecasts.loc[timestamp, "conflictEvents"])
                )
                exchange_rate = Decimal(
                    str(external_forecasts.loc[timestamp, "exchangeRate"])
                )
            else:
                # Return the supplied Decimals, not float64 conversions.
                original = bundle.forecasts[index]
                rainfall = original.rainfallMm
                conflict = original.conflictEvents
                exchange_rate = original.exchangeRate

            predictions.append(
                ForecastMonthPrediction(
                    month=month,
                    foodPrice=Decimal(
                        str(food_forecasts.loc[timestamp])
                    ),
                    rainfallMm=rainfall,
                    conflictEvents=conflict,
                    exchangeRate=exchange_rate,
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

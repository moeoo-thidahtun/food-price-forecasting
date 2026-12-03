"""Forecast food prices using a configurable ARIMAX order."""

import numpy as np
import pandas as pd
from statsmodels.tsa.statespace.sarimax import SARIMAX

from app.models import (
    ForecastModelDetails,
    ForecastPreparationRequest,
)
from app.preparation import prepare_time_series


def forecast_food_prices(
        request: ForecastPreparationRequest,
        future_external_factors: pd.DataFrame,
        *,
        order: tuple[int, int, int] = (1, 1, 1),
) -> tuple[pd.Series, ForecastModelDetails]:
    food_prices, historical_factors, forecast_months = (
        prepare_time_series(request)
    )

    expected_columns = [
        "rainfallMm",
        "conflictEvents",
        "exchangeRate",
    ]

    if not food_prices.index.equals(historical_factors.index):
        raise ValueError(
            "Historical food prices and external factors are not aligned"
        )

    if list(historical_factors.columns) != expected_columns:
        raise ValueError(
            "Historical external-factor columns are not in the required order"
        )

    if not np.isfinite(historical_factors.to_numpy()).all():
        raise ValueError(
            "Historical external factors must contain finite values"
        )

    if np.isinf(food_prices.to_numpy()).any():
        raise ValueError(
            "Historical food prices must not contain infinite values"
        )

    if not isinstance(future_external_factors, pd.DataFrame):
        raise ValueError(
            "Future external factors must be a pandas DataFrame"
        )

    if list(future_external_factors.columns) != expected_columns:
        raise ValueError(
            "Future external factors must have columns in this order: "
            "rainfallMm, conflictEvents, exchangeRate"
        )

    if len(future_external_factors) != len(forecast_months):
        raise ValueError(
            "Future external factors must contain exactly three rows"
        )

    if not isinstance(
            future_external_factors.index,
            pd.DatetimeIndex,
    ):
        raise ValueError(
            "Future external factors must have a DatetimeIndex"
        )

    if not future_external_factors.index.equals(forecast_months):
        raise ValueError(
            "Future external factors must match the requested forecast dates"
        )

    if any(
            dtype.kind not in "iuf"
            for dtype in future_external_factors.dtypes
    ):
        raise ValueError(
            "Future external factors must contain real numeric columns"
        )

    try:
        future_factors = future_external_factors.astype(
            "float64",
            copy=True,
        )
    except (TypeError, ValueError, OverflowError) as error:
        raise ValueError(
            "Future external factors cannot be converted to float64"
        ) from error

    if not np.isfinite(future_factors.to_numpy()).all():
        raise ValueError(
            "Future external factors must contain finite values"
        )

    if (
            future_factors[
                ["rainfallMm", "conflictEvents"]
            ].to_numpy() < 0
    ).any():
        raise ValueError(
            "Future external factors must have nonnegative "
            "rainfall and conflict values"
        )

    if (future_factors["exchangeRate"].to_numpy() <= 0).any():
        raise ValueError(
            "Future external factors must have strictly positive "
            "exchange rates"
        )

    future_factors.index = forecast_months

    try:
        model = SARIMAX(
            food_prices,
            exog=historical_factors,
            order=order,
            seasonal_order=(0, 0, 0, 0),
            trend="n",
            enforce_stationarity=True,
            enforce_invertibility=True,
            simple_differencing=False,
            missing="none",
        )

        fitted = model.fit(
            method="powell",
            maxiter=300,
            disp=False,
            cov_type="none",
        )

        if not fitted.mle_retvals.get("converged", False):
            raise ValueError("model fitting did not converge")

        if not np.isfinite(
                np.asarray(fitted.params, dtype="float64")
        ).all():
            raise ValueError(
                "model fitting produced nonfinite parameters"
            )

        if not np.isfinite(fitted.llf):
            raise ValueError(
                "model fitting produced a nonfinite likelihood"
            )

        prediction = fitted.forecast(
            steps=len(forecast_months),
            exog=future_factors,
        )

        if not isinstance(prediction, pd.Series):
            raise ValueError(
                "model did not return a dated forecast series"
            )

        if len(prediction) != len(forecast_months):
            raise ValueError(
                "model returned an unexpected forecast length"
            )

        if not prediction.index.equals(forecast_months):
            raise ValueError(
                "forecast dates do not match the requested months"
            )

        values = prediction.to_numpy(
            dtype="float64",
            copy=True,
        )

        if not np.isfinite(values).all():
            raise ValueError(
                "model produced nonfinite food-price predictions"
            )

        if np.any(values <= 0):
            raise ValueError(
                "food-price predictions must be strictly positive"
            )

        forecasts = pd.Series(
            values,
            index=forecast_months,
            name="foodPrice",
            dtype="float64",
        )

        information = ForecastModelDetails(
            modelName="ARIMAX",
            parameters={
                "order": str(order),
                "seasonalOrder": "(0, 0, 0, 0)",
                "trend": "n",
                "exogenousFactors": (
                    "rainfallMm,conflictEvents,exchangeRate"
                ),
                "estimationMethod": "statespace",
                "optimizer": "powell",
                "maxiter": "300",
                "covType": "none",
                "enforceStationarity": "true",
                "enforceInvertibility": "true",
                "simpleDifferencing": "false",
                "missingTargetHandling": (
                    "state-space; no imputation or dropped months"
                ),
            },
        )

        return forecasts, information

    except Exception as error:
        raise ValueError(
            f"foodPrice forecasting failed: {error}"
        ) from error

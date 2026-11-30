"""Convert a validated request into aligned numeric time series."""

import numpy as np
import pandas as pd

from app.models import ForecastPreparationRequest

def prepare_time_series(
        request: ForecastPreparationRequest,
) -> tuple[pd.Series, pd.DataFrame, pd.DatetimeIndex]:
    historical_months = pd.DatetimeIndex(
        [row.month for row in request.history],
        freq="MS",
        name="month",
    )

    historical_data = [
        {
            "foodPrice": row.foodPrice,
            "rainfallMm": row.rainfallMm,
            "conflictEvents": row.conflictEvents,
            "exchangeRate": row.exchangeRate,
        }
        for row in request.history
    ]

    # Numeric conversion turns missing food prices into NaN.
    try:
        history = pd.DataFrame(
            historical_data,
            index=historical_months,
            dtype="float64",
        )
    except (OverflowError, ValueError) as error:
        raise ValueError(
            "Historical measurements cannot be converted to float64"
        ) from error

    # Finite Decimal values can overflow when converted to float64.
    if np.isinf(history.to_numpy()).any():
        raise ValueError(
            "Historical measurements exceed the finite float64 range"
        )

    food_prices = history["foodPrice"].copy()

    external_factors = history[
        ["rainfallMm", "conflictEvents", "exchangeRate"]
    ].copy()

    forecast_months = pd.DatetimeIndex(
        request.forecastMonths,
        freq="MS",
        name="month",
    )

    return food_prices, external_factors, forecast_months

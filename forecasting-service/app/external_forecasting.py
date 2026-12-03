"""Forecast external factors using configurable model orders."""

import logging

import numpy as np
import pandas as pd
from statsmodels.tsa.arima.model import ARIMA
from statsmodels.tsa.statespace.sarimax import SARIMAX

from app.models import (
    ForecastModelDetails,
    ForecastPreparationRequest,
)
from app.preparation import prepare_time_series


logger = logging.getLogger(__name__)


def forecast_external_factors(
        request: ForecastPreparationRequest,
        *,
        rainfall_order: tuple[int, int, int] = (1, 0, 1),
        rainfall_seasonal_order: tuple[int, int, int, int] = (
                1, 1, 1, 12
        ),
        conflict_order: tuple[int, int, int] = (1, 0, 1),
        exchange_rate_order: tuple[int, int, int] = (1, 1, 1),
) -> tuple[pd.DataFrame, dict[str, ForecastModelDetails]]:
    _, historical_factors, forecast_months = prepare_time_series(
        request
    )

    forecasts = pd.DataFrame(index=forecast_months)
    model_information = {}

    configurations = [
        (
            "rainfallMm",
            "rainfall",
            rainfall_order,
            rainfall_seasonal_order,
            "n",
        ),
        (
            "conflictEvents",
            "conflict",
            conflict_order,
            None,
            "c",
        ),
        (
            "exchangeRate",
            "exchangeRate",
            exchange_rate_order,
            None,
            "n",
        ),
    ]

    for column, metadata_key, order, seasonal_order, trend in configurations:
        try:
            series = historical_factors[column]

            if seasonal_order is not None:
                model_name = "SARIMA"

                model = SARIMAX(
                    series,
                    order=order,
                    seasonal_order=seasonal_order,
                    trend=trend,
                    enforce_stationarity=True,
                    enforce_invertibility=True,
                )

                fitted = model.fit(
                    method="powell",
                    maxiter=300,
                    disp=False,
                    cov_type="none",
                )
            else:
                model_name = "ARIMA"

                model = ARIMA(
                    series,
                    order=order,
                    trend=trend,
                    enforce_stationarity=True,
                    enforce_invertibility=True,
                )

                fitted = model.fit(
                    method="statespace",
                    method_kwargs={
                        "method": "powell",
                        "maxiter": 300,
                        "disp": False,
                    },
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

            prediction = fitted.forecast(steps=len(forecast_months))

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
                    "model produced nonfinite predictions"
                )

            clipped_count = 0

            if column == "exchangeRate":
                if np.any(values <= 0):
                    raise ValueError(
                        "exchange-rate predictions must be "
                        "strictly positive"
                    )
            else:
                clipped_count = int(np.count_nonzero(values < 0))

                if clipped_count:
                    logger.warning(
                        "%s: clipped %d negative finite "
                        "prediction(s) to zero",
                        column,
                        clipped_count,
                    )
                    values = np.maximum(values, 0.0)

            forecasts[column] = values

            parameters = {
                "order": str(order),
                "trend": trend,
                "estimationMethod": "statespace",
                "optimizer": "powell",
                "maxiter": "300",
                "covType": "none",
                "enforceStationarity": "true",
                "enforceInvertibility": "true",
                "clippedNegativeCount": str(clipped_count),
            }

            if seasonal_order is not None:
                parameters["seasonalOrder"] = str(seasonal_order)

            if clipped_count:
                parameters["warnings"] = (
                    f"{clipped_count} negative finite "
                    f"{column} prediction(s) clipped to zero"
                )

            model_information[metadata_key] = ForecastModelDetails(
                modelName=model_name,
                parameters=parameters,
            )

        except Exception as error:
            raise ValueError(
                f"{column} forecasting failed: {error}"
            ) from error

    return forecasts, model_information

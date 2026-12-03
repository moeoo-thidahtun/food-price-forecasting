"""Read unfilled monthly data and prepare leakage-free historical folds."""

from datetime import timezone
from uuid import uuid4

import numpy as np
import pandas as pd

from app.models import ForecastPreparationRequest

FACTORS = ["rainfallMm", "conflictEvents", "exchangeRate"]
COLUMNS = ["month", "foodPrice", *FACTORS]


def load_unfilled_csv(path) -> pd.DataFrame:
    raw = pd.read_csv(
        path,
        dtype=str,
        keep_default_na=False,
    )

    if list(raw.columns) != COLUMNS:
        raise ValueError(
            f"CSV columns must be exactly: {', '.join(COLUMNS)}"
        )

    if raw.empty:
        raise ValueError("The evaluation CSV contains no observations")

    months = pd.DatetimeIndex(
        pd.to_datetime(
            raw["month"],
            format="%Y-%m-%d",
            errors="raise",
        ),
        name="month",
    )

    if months.hasnans or months.has_duplicates:
        raise ValueError("Months must be nonmissing and unique")

    if (months.day != 1).any():
        raise ValueError("Every month must be a first-of-month date")

    data = pd.DataFrame(index=months)

    for column in COLUMNS[1:]:
        # values = raw[column].mask(raw[column].eq(""), np.nan)
        values = raw[column].replace(["", "NULL"], np.nan)
        numeric = pd.to_numeric(values, errors="raise").astype("float64")

        if np.isinf(numeric.to_numpy()).any():
            raise ValueError(
                f"{column} contains infinite measurements"
            )

        data[column] = numeric.to_numpy()

    for column in ("rainfallMm", "conflictEvents"):
        if (data[column].dropna() < 0).any():
            raise ValueError(
                f"{column} contains negative observed measurements"
            )

    if (data["exchangeRate"].dropna() <= 0).any():
        raise ValueError(
            "Observed exchange rates must be strictly positive"
        )

    data = data.sort_index()

    calendar = pd.date_range(
        data.index[0],
        data.index[-1],
        freq="MS",
        name="month",
    )

    # Add absent calendar rows, but do not impute measurements.
    return data.reindex(calendar)


def chronological_periods(data: pd.DataFrame) -> dict:
    if len(data) < 60:
        raise ValueError(
            "At least 60 calendar months are required for "
            "initial training, 12-month validation and 12-month final evaluation"
        )

    end = data.index[-1]
    final_start = end - pd.DateOffset(months=11)
    validation_start = end - pd.DateOffset(months=23)
    validation_end = final_start - pd.DateOffset(months=1)

    initial_training = data.loc[
        : validation_start - pd.DateOffset(months=1)
    ].tail(120)

    valid_prices = (
            initial_training["foodPrice"].notna()
            & (initial_training["foodPrice"] > 0)
    )

    if int(valid_prices.sum()) < 36:
        raise ValueError(
            "Fewer than 36 positive observed prices are available "
            "in the initial training window"
        )

    return {
        "validation": (validation_start, validation_end),
        "final": (final_start, end),
    }


def prepare_fold(
        data: pd.DataFrame,
        cutoff,
        region_id: int,
        food_id: int,
        unit: str,
) -> ForecastPreparationRequest:
    cutoff = pd.Timestamp(cutoff)

    if cutoff not in data.index:
        raise ValueError("Cutoff is outside the monthly dataset")

    start = cutoff - pd.DateOffset(months=119)

    training = data.loc[start:cutoff].copy()

    if pd.isna(training.loc[cutoff, "foodPrice"]):
        raise ValueError("Cutoff has no observed food price")

    if (training["foodPrice"].dropna() <= 0).any():
        raise ValueError(
            "Training contains a nonpositive observed food price"
        )

    observed_prices = int(training["foodPrice"].notna().sum())

    if observed_prices < 36:
        raise ValueError(
            "Training has fewer than 36 observed food-price months"
        )

    factor_diagnostics = {}

    for column, diagnostic_name in (
            ("rainfallMm", "rainfall"),
            ("conflictEvents", "conflict"),
            ("exchangeRate", "exchangeRate"),
    ):
        observed = training[column].dropna()

        if observed.empty:
            raise ValueError(
                f"Training has no observed {column}; mean imputation is unavailable"
            )

        mean = float(observed.mean())

        if not np.isfinite(mean):
            raise ValueError(
                f"Training mean for {column} is not finite"
            )

        factor_diagnostics[diagnostic_name] = {
            "observedCount": int(observed.size),
            "imputedCount": int(training[column].isna().sum()),
            "observedMean": mean,
        }

        training[column] = training[column].fillna(mean)

    current_gap = 0
    longest_gap = 0

    for missing in training["foodPrice"].isna():
        current_gap = current_gap + 1 if missing else 0
        longest_gap = max(longest_gap, current_gap)

    history = []

    for month, row in training.iterrows():
        history.append(
            {
                "month": month.date(),
                "foodPrice": (
                    None
                    if pd.isna(row["foodPrice"])
                    else float(row["foodPrice"])
                ),
                "rainfallMm": float(row["rainfallMm"]),
                "conflictEvents": float(row["conflictEvents"]),
                "exchangeRate": float(row["exchangeRate"]),
            }
        )

    future_months = [
        (cutoff + pd.DateOffset(months=step)).date()
        for step in (1, 2, 3)
    ]

    # Evaluation metadata represents the completed cutoff month.
    prepared_at = (
            cutoff + pd.DateOffset(months=1)
    ).to_pydatetime().replace(tzinfo=timezone.utc)

    return ForecastPreparationRequest.model_validate(
        {
            "requestId": uuid4(),
            "contractVersion": "1.0",
            "regionId": region_id,
            "foodId": food_id,
            "unit": unit,
            "currency": "MMK",
            "preparedAt": prepared_at,
            "forecastOrigin": cutoff.date(),
            "horizon": 3,
            "forecastMonths": future_months,
            "history": history,
            "diagnostics": {
                "trainingStartMonth": training.index[0].date(),
                "trainingEndMonth": cutoff.date(),
                "calendarMonthCount": len(training),
                "observedFoodPriceCount": observed_prices,
                "missingFoodPriceCount": (
                        len(training) - observed_prices
                ),
                "longestConsecutiveMissingGap": longest_gap,
                "latestObservedFoodPriceMonth": cutoff.date(),
                "dataAgeMonths": 1,
                **factor_diagnostics,
            },
        }
    )

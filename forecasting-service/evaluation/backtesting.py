"""Rolling-origin evaluation, metrics and matched baseline comparisons."""

import json
from time import perf_counter

import numpy as np
import pandas as pd

from app.external_forecasting import forecast_external_factors
from app.food_price_forecasting import forecast_food_prices
from evaluation.data import prepare_fold


DEFAULT_ORDERS = {
    "rainfall_order": (1, 0, 1),
    "rainfall_seasonal_order": (1, 1, 1, 12),
    "conflict_order": (1, 0, 1),
    "exchange_rate_order": (1, 1, 1),
    "food_order": (1, 1, 1),
}

CANDIDATES = {
    "current": dict(DEFAULT_ORDERS),
    "rainfall_simpler": {
        **DEFAULT_ORDERS,
        "rainfall_order": (0, 0, 1),
        "rainfall_seasonal_order": (0, 1, 1, 12),
    },
    "conflict_simpler": {
        **DEFAULT_ORDERS,
        "conflict_order": (1, 0, 0),
    },
    "exchange_simpler": {
        **DEFAULT_ORDERS,
        "exchange_rate_order": (0, 1, 1),
    },
    "food_simpler": {
        **DEFAULT_ORDERS,
        "food_order": (1, 1, 0),
    },
}

BASELINES = ("naive", "seasonal_naive")


def origins_for_period(start, end) -> pd.DatetimeIndex:
    return pd.date_range(
        pd.Timestamp(start) - pd.DateOffset(months=1),
        pd.Timestamp(end) - pd.DateOffset(months=3),
        freq="MS",
        name="origin",
        )


def calculate_mape(actual, predicted) -> dict:
    actual = np.asarray(actual, dtype="float64")
    predicted = np.asarray(predicted, dtype="float64")

    if actual.shape != predicted.shape:
        raise ValueError("Actual and predicted arrays must have equal shapes")

    valid_actual = np.isfinite(actual) & (actual > 0)
    valid_prediction = np.isfinite(predicted) & (predicted > 0)
    evaluated = valid_actual & valid_prediction

    count = int(evaluated.sum())
    scoreable = int(valid_actual.sum())

    mape = None

    if count:
        with np.errstate(over="raise", divide="raise", invalid="raise"):
            errors = (
                    np.abs(
                        (actual[evaluated] - predicted[evaluated])
                        / actual[evaluated]
                    )
                    * 100.0
            )
            mape = float(errors.mean())

    return {
        "mape": mape,
        "scoreable_pairs": scoreable,
        "evaluated_pairs": count,
        "missing_actual_pairs": int(np.isnan(actual).sum()),
        "zero_actual_pairs": int((actual == 0).sum()),
        "invalid_actual_pairs": int(
            (
                    (~np.isfinite(actual) & ~np.isnan(actual))
                    | (actual < 0)
            ).sum()
        ),
        "unscored_valid_actual_pairs": int(
            (valid_actual & ~valid_prediction).sum()
        ),
        "coverage": count / scoreable if scoreable else None,
    }


def run_period(
        data: pd.DataFrame,
        start,
        end,
        profiles: dict,
        region_id: int,
        food_id: int,
        unit: str,
        *,
        progress: bool = False,
) -> tuple[pd.DataFrame, pd.DataFrame]:
    pair_records = []
    run_records = []

    methods = [
        *profiles,
        *BASELINES,
    ]

    for cutoff in origins_for_period(start, end):
        if progress:
            print(f"Origin {cutoff.date()}", flush=True)

        months = pd.date_range(
            cutoff + pd.DateOffset(months=1),
            periods=3,
            freq="MS",
            name="month",
            )

        request = None
        eligibility_error = ""

        try:
            request = prepare_fold(
                data,
                cutoff,
                region_id,
                food_id,
                unit,
            )
        except ValueError as error:
            eligibility_error = str(error)

        for method in methods:
            started = perf_counter()
            prediction = None
            metadata = ""
            error_message = eligibility_error
            stage = "eligibility"
            status = "ineligible"

            if request is not None:
                try:
                    if method in BASELINES:
                        stage = "baseline"

                        if method == "naive":
                            values = [
                                         float(data.loc[cutoff, "foodPrice"])
                                     ] * 3
                        else:
                            values = []

                            for month in months:
                                reference = month - pd.DateOffset(months=12)
                                value = data.loc[reference, "foodPrice"]

                                values.append(
                                    float(value)
                                    if pd.notna(value)
                                       and np.isfinite(value)
                                       and value > 0
                                    else np.nan
                                )

                        prediction = pd.Series(
                            values,
                            index=months,
                            dtype="float64",
                        )

                        status = (
                            "success"
                            if prediction.notna().all()
                            else "unavailable"
                        )

                        if status == "unavailable":
                            error_message = (
                                "A seasonal reference price is missing or invalid"
                            )

                    else:
                        options = profiles[method]

                        external_options = {
                            key: value
                            for key, value in options.items()
                            if key != "food_order"
                        }

                        stage = "external"

                        future_external, external_models = (
                            forecast_external_factors(
                                request,
                                **external_options,
                            )
                        )

                        stage = "foodPrice"

                        prediction, food_model = forecast_food_prices(
                            request,
                            future_external,
                            order=options["food_order"],
                        )

                        stage = "forecast_validation"

                        if (
                                not isinstance(prediction, pd.Series)
                                or len(prediction) != 3
                                or not prediction.index.equals(months)
                        ):
                            raise ValueError(
                                "Food-price predictions have invalid shape or dates"
                            )

                        values = prediction.to_numpy(dtype="float64")

                        if (
                                not np.isfinite(values).all()
                                or np.any(values <= 0)
                        ):
                            raise ValueError(
                                "Food-price predictions must be finite and positive"
                            )

                        metadata = json.dumps(
                            {
                                "external": {
                                    name: model.model_dump()
                                    for name, model in external_models.items()
                                },
                                "foodPrice": food_model.model_dump(),
                            }
                        )

                        status = "success"

                except Exception as error:
                    status = "failed"
                    prediction = None
                    metadata = ""
                    error_message = str(error)

            run_records.append(
                {
                    "method": method,
                    "origin": cutoff,
                    "status": status,
                    "stage": stage,
                    "error": error_message,
                    "elapsed_seconds": perf_counter() - started,
                    "model_metadata": metadata,
                }
            )

            for horizon, month in enumerate(months, start=1):
                value = (
                    np.nan
                    if prediction is None
                    else float(prediction.loc[month])
                )

                point_status = status

                if status == "unavailable":
                    point_status = (
                        "success"
                        if np.isfinite(value) and value > 0
                        else "unavailable"
                    )

                pair_records.append(
                    {
                        "method": method,
                        "origin": cutoff,
                        "month": month,
                        "horizon": horizon,
                        "actual": data.loc[month, "foodPrice"],
                        "prediction": value,
                        "status": point_status,
                    }
                )

    return (
        pd.DataFrame(pair_records),
        pd.DataFrame(run_records),
    )


def summarize(
        pairs: pd.DataFrame,
        runs: pd.DataFrame,
) -> pd.DataFrame:
    records = []

    for method, method_pairs in pairs.groupby("method", sort=False):
        method_runs = runs.loc[runs["method"] == method]

        eligible = method_pairs.loc[
            method_pairs["status"] != "ineligible"
            ]

        stats = calculate_mape(
            eligible["actual"],
            eligible["prediction"],
        )

        record = {
            "method": method,
            "planned_origins": len(method_runs),
            "ineligible_origins": int(
                (method_runs["status"] == "ineligible").sum()
            ),
            "successful_origins": int(
                (method_runs["status"] == "success").sum()
            ),
            "failed_origins": int(
                (method_runs["status"] == "failed").sum()
            ),
            "unavailable_baseline_origins": int(
                (method_runs["status"] == "unavailable").sum()
            ),
            "available_pair_mape": stats.pop("mape"),
            **stats,
            "elapsed_seconds": float(
                method_runs["elapsed_seconds"].sum()
            ),
        }

        for horizon in (1, 2, 3):
            horizon_pairs = eligible.loc[
                eligible["horizon"] == horizon
                ]

            horizon_stats = calculate_mape(
                horizon_pairs["actual"],
                horizon_pairs["prediction"],
            )

            record[f"h{horizon}_mape"] = horizon_stats["mape"]
            record[f"h{horizon}_evaluated_pairs"] = (
                horizon_stats["evaluated_pairs"]
            )

        records.append(record)

    return pd.DataFrame(records)


def matched_comparisons(pairs: pd.DataFrame) -> pd.DataFrame:
    records = []
    keys = ["origin", "month", "horizon"]

    methods = [
        method
        for method in pairs["method"].unique()
        if method not in BASELINES
    ]

    for method in methods:
        model_pairs = pairs.loc[
            (pairs["method"] == method)
            & (pairs["status"] != "ineligible"),
            [*keys, "actual", "prediction"],
        ]

        for baseline in BASELINES:
            baseline_pairs = pairs.loc[
                (pairs["method"] == baseline)
                & (pairs["status"] != "ineligible"),
                [*keys, "prediction"],
            ]

            joined = model_pairs.merge(
                baseline_pairs,
                on=keys,
                how="inner",
                suffixes=("_model", "_baseline"),
                validate="one_to_one",
            )

            actual = joined["actual"].to_numpy(dtype="float64")
            model = joined["prediction_model"].to_numpy(dtype="float64")
            reference = joined["prediction_baseline"].to_numpy(
                dtype="float64"
            )

            scoreable = np.isfinite(actual) & (actual > 0)
            model_available = np.isfinite(model) & (model > 0)
            baseline_available = (
                    np.isfinite(reference) & (reference > 0)
            )

            common = (
                    scoreable
                    & model_available
                    & baseline_available
            )

            denominator = int(scoreable.sum())

            records.append(
                {
                    "method": method,
                    "baseline": baseline,
                    "scoreable_pairs": denominator,
                    "matched_pairs": int(common.sum()),
                    "model_coverage": (
                        int((scoreable & model_available).sum())
                        / denominator
                        if denominator else None
                    ),
                    "baseline_coverage": (
                        int((scoreable & baseline_available).sum())
                        / denominator
                        if denominator else None
                    ),
                    "model_matched_mape": calculate_mape(
                        actual[common],
                        model[common],
                    )["mape"],
                    "baseline_matched_mape": calculate_mape(
                        actual[common],
                        reference[common],
                    )["mape"],
                }
            )

    return pd.DataFrame(records)


def select_candidate(summary: pd.DataFrame) -> str | None:
    candidates = summary.loc[
        summary["method"].isin(CANDIDATES)
        & (summary["scoreable_pairs"] > 0)
        & (
                summary["evaluated_pairs"]
                == summary["scoreable_pairs"]
        )
        & summary["available_pair_mape"].notna()
        ]

    candidates = candidates.loc[
        np.isfinite(candidates["available_pair_mape"])
    ]

    if candidates.empty:
        return None

    # Stable ordering prefers the earlier declared candidate on a tie.
    return candidates.sort_values(
        "available_pair_mape",
        kind="stable",
    ).iloc[0]["method"]

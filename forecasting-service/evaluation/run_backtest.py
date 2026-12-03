"""Manual single-series evaluation entry point."""
import pandas as pd
import argparse
import hashlib
import json
import platform
from datetime import datetime, timezone
from importlib.metadata import version
from pathlib import Path

from evaluation.backtesting import (
    CANDIDATES,
    matched_comparisons,
    origins_for_period,
    run_period,
    select_candidate,
    summarize,
)
from evaluation.data import (
    chronological_periods,
    load_unfilled_csv,
    prepare_fold,
)


LIMITATIONS = [
    "Retrospective evaluation uses the supplied data snapshot.",
    "Historical release delays and revisions are not reconstructed.",
    "Only five predeclared pipeline configurations are compared.",
    "One model order is changed at a time; interactions are not searched.",
    "Overlapping origin/horizon pairs are not independent observations.",
    "MAPE can be unstable for very small positive actual prices.",
    "Results apply only to the selected region-food-unit series.",
    "A selected configuration does not change production defaults.",
]


def save_json(path: Path, value):
    path.write_text(
        json.dumps(
            value,
            indent=2,
            default=str,
            allow_nan=False,
        ) + "\n",
        encoding="utf-8",
        )


def save_period(output, name, pairs, runs):
    summary = summarize(pairs, runs)

    pairs.to_csv(
        output / f"{name}_pairs.csv",
        index=False,
        )

    runs.to_csv(
        output / f"{name}_runs.csv",
        index=False,
        )

    summary.to_csv(
        output / f"{name}_summary.csv",
        index=False,
        )

    matched_comparisons(pairs).to_csv(
        output / f"{name}_matched_comparisons.csv",
        index=False,
        )

    return summary


def main():
    parser = argparse.ArgumentParser(
        description="Offline backtesting for one region-food-unit series"
    )

    parser.add_argument("--csv", required=True)
    parser.add_argument("--region-id", required=True, type=int)
    parser.add_argument("--food-id", required=True, type=int)
    parser.add_argument("--unit", required=True)

    parser.add_argument(
        "--mode",
        choices=["check", "smoke", "full"],
        default="check",
    )

    parser.add_argument("--output")

    args = parser.parse_args()

    if (
            args.region_id <= 0
            or args.food_id <= 0
            or not args.unit.strip()
    ):
        parser.error("Positive identifiers and a nonblank unit are required")

    if args.mode != "check" and not args.output:
        parser.error("--output is required for smoke and full modes")

    source = Path(args.csv)
    data = load_unfilled_csv(source)
    periods = chronological_periods(data)

    print(f"Series: {args.region_id}, {args.food_id}, {args.unit}")
    print(f"Data: {data.index[0].date()} through {data.index[-1].date()}")

    eligible_validation_origins = []

    for phase, (start, end) in periods.items():
        eligible = 0

        for cutoff in origins_for_period(start, end):
            try:
                prepare_fold(
                    data,
                    cutoff,
                    args.region_id,
                    args.food_id,
                    args.unit,
                )
                eligible += 1

                if phase == "validation":
                    eligible_validation_origins.append(cutoff)

            except ValueError as error:
                print(
                    f"{phase}: ineligible {cutoff.date()}: {error}"
                )

        print(
            f"{phase}: {start.date()} through {end.date()}, "
            f"{eligible} eligible origins"
        )

    if args.mode == "check":
        print("Check completed. No models were fitted.")
        return

    output = Path(args.output)

    # Prevent accidental replacement of an existing evaluation run.
    output.mkdir(parents=True, exist_ok=False)

    manifest = {
        "createdAt": datetime.now(timezone.utc).isoformat(),
        "mode": args.mode,
        "source": str(source.resolve()),
        "sourceSha256": hashlib.sha256(
            source.read_bytes()
        ).hexdigest(),
        "regionId": args.region_id,
        "foodId": args.food_id,
        "unit": args.unit,
        "currency": "MMK",
        "python": platform.python_version(),
        "packages": {
            name: version(name)
            for name in ("pandas", "numpy", "scipy", "statsmodels")
        },
        "periods": {
            name: {
                "start": str(start.date()),
                "end": str(end.date()),
            }
            for name, (start, end) in periods.items()
        },
        "candidates": CANDIDATES,
        "selectionRule": (
            "Lowest validation MAPE among pipeline candidates "
            "with complete scoreable-pair coverage"
        ),
        "limitations": LIMITATIONS,
    }

    save_json(output / "manifest.json", manifest)

    validation_start, validation_end = periods["validation"]

    if args.mode == "smoke":
        if not eligible_validation_origins:
            raise ValueError("No eligible validation origin is available")

        cutoff = eligible_validation_origins[0]

        smoke_start = cutoff + pd.DateOffset(months=1)
        smoke_end = cutoff + pd.DateOffset(months=3)

        pairs, runs = run_period(
            data,
            smoke_start,
            smoke_end,
            {"current": CANDIDATES["current"]},
            args.region_id,
            args.food_id,
            args.unit,
            progress=True,
        )

        summary = save_period(output, "smoke", pairs, runs)
        print(summary.to_string(index=False))
        print("Smoke run only: these are not final accuracy results.")
        return

    validation_pairs, validation_runs = run_period(
        data,
        validation_start,
        validation_end,
        CANDIDATES,
        args.region_id,
        args.food_id,
        args.unit,
        progress=True,
    )

    validation_summary = save_period(
        output,
        "validation",
        validation_pairs,
        validation_runs,
    )

    selected = select_candidate(validation_summary)

    selection = {
        "selectedCandidate": selected,
        "orders": CANDIDATES[selected] if selected else None,
        "selectedBeforeFinalEvaluation": True,
        "productionDefaultsChanged": False,
        "reason": (
            "Lowest validation MAPE with complete scoreable-pair coverage"
            if selected
            else "No candidate met the selection requirements"
        ),
    }

    # Save the decision before running final-period forecasting.
    save_json(output / "selection.json", selection)

    print(validation_summary.to_string(index=False))

    if selected is None:
        print("Selection is inconclusive. Final evaluation was not run.")
        return

    print(f"Locked candidate: {selected}")

    final_start, final_end = periods["final"]

    final_pairs, final_runs = run_period(
        data,
        final_start,
        final_end,
        {selected: CANDIDATES[selected]},
        args.region_id,
        args.food_id,
        args.unit,
        progress=True,
    )

    final_summary = save_period(
        output,
        "final",
        final_pairs,
        final_runs,
    )

    print(final_summary.to_string(index=False))
    print("Evaluation completed. Production defaults were not changed.")


if __name__ == "__main__":
    main()

"""Export schemas and Python wire output for Java verification."""

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import simplejson

from app.main import app
from app.models import ForecastPreparationRequest, ForecastResponse
from app.wire import dumps


def main():
    contracts = ROOT / "contracts"
    contracts.mkdir(exist_ok=True)

    documents = (
        (
            "request.schema.json",
            ForecastPreparationRequest.model_json_schema(),
        ),
        (
            "proposed-response.schema.json",
            ForecastResponse.model_json_schema(),
        ),
        ("openapi.json", app.openapi()),
    )

    for filename, document in documents:
        (contracts / filename).write_text(
            json.dumps(document, indent=2) + "\n",
            encoding="utf-8",
            )

    if len(sys.argv) > 1:
        output = Path(sys.argv[1])
        output.mkdir(parents=True, exist_ok=True)

        fixtures = ROOT / "tests" / "fixtures"

        cases = (
            (
                "step2-prepared-request.json",
                "python-request.json",
                ForecastPreparationRequest,
            ),
            (
                "java-failed-response.json",
                "python-failed-response.json",
                ForecastResponse,
            ),
        )

        for source, target, model in cases:
            data = simplejson.loads(
                (fixtures / source).read_text(encoding="utf-8"),
                use_decimal=True,
            )

            validated = model.model_validate(data)

            (output / target).write_text(
                dumps(validated),
                encoding="utf-8",
            )

    print(
        "Exported request schema, proposed response schema, "
        "and OpenAPI document."
    )


if __name__ == "__main__":
    main()

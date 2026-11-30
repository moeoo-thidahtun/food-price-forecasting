# Food Price Forecasting Service — Step 3.1

Step 3.1 is completed and locally verified.

This separate Python FastAPI service provides forecasting API contracts,
request validation, a health check, and a generation endpoint placeholder.

It does not generate forecasts or connect to PostgreSQL.
Spring Boot owns data preparation and persistence.

Step 3.2 has not started.

## Project location

```text
C:\Users\thidahtun\Projects\food-price-forecasting\forecasting-service
```

Repository layout:

```text
food-price-forecasting/
├── src/                       # Spring Boot
├── frontend/
├── pom.xml
└── forecasting-service/       # Python FastAPI
```

Run the commands below from:

```powershell
cd C:\Users\thidahtun\Projects\food-price-forecasting\forecasting-service
```

## Verified environment and results

Local verification used Python 3.12.10.

| Check | Result |
| --- | --- |
| Dependencies installed | Passed |
| pip check | Passed |
| Required library imports | Passed |
| requirements-lock.txt | Generated |
| Automated tests | 39 passed, 1 warning |
| Health endpoint | Passed |
| Generation placeholder | Expected HTTP 501 |
| Contract documentation export | Completed |
| Java–Python round-trip verification | Passed |

See VALIDATION.md for the complete verification record and approved
response-contract decisions.

## Initial setup

Skip this section if the virtual environment and dependencies are already
installed.

Create a Python 3.12 virtual environment:

```powershell
py -3.12 -m venv .venv
```

Upgrade pip:

```powershell
.\.venv\Scripts\python.exe -m pip install --upgrade pip
```

Confirm the interpreter:

```powershell
.\.venv\Scripts\python.exe --version
```

Activation is optional. These instructions use the virtual environment's
Python executable directly.

## Dependencies

requirements.txt:

```text
fastapi==0.115.12
uvicorn==0.34.2
pydantic==2.11.5
pandas==2.2.3
numpy==2.2.6
statsmodels==0.14.4
scipy==1.15.3
simplejson==3.20.1
```

requirements-dev.txt:

```text
-r requirements.txt
pytest==8.3.5
httpx==0.28.1
```

SciPy 1.15.3 is pinned for compatibility with statsmodels 0.14.4.

simplejson preserves decimal measurements as JSON numbers without
rounding them through binary floating-point values.

The scientific libraries are installed for subsequent implementation.
Step 3.1 does not fit or execute forecasting models.

## Install dependencies

For an initial setup without a lock file:

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
```

For recreating the already verified environment, use the existing lock file:

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements-lock.txt
```

Choose the command appropriate to your setup; running both is unnecessary.

## Verify dependencies

```powershell
.\.venv\Scripts\python.exe -m pip check
```

Expected output:

```text
No broken requirements found.
```

Verify imports without fitting any model:

```powershell
.\.venv\Scripts\python.exe -c "import fastapi, uvicorn, pydantic, pandas, numpy, statsmodels.api, scipy, pytest, httpx, simplejson; print('All dependency imports passed')"
```

Expected output:

```text
All dependency imports passed
```

Both checks passed in the verified local environment.

## Lock file

requirements-lock.txt has already been generated from the verified
installation.

It records direct and indirect dependency versions.

If dependencies are intentionally changed later, repeat the installation
checks and tests before regenerating it:

```powershell
.\.venv\Scripts\python.exe -m pip freeze |
    Set-Content -Encoding utf8 requirements-lock.txt
```

Keep requirements.txt, requirements-dev.txt, and requirements-lock.txt in
version control.

Do not commit .venv/.

The lock file records package versions. It does not install Python or
guarantee compatibility with another Python version or operating system.

## Run tests

```powershell
.\.venv\Scripts\python.exe -m pytest -q
```

Recorded local result:

```text
39 passed, 1 warning
```

Tests do not require PostgreSQL, Spring Boot, or a running FastAPI server.

The warning did not prevent successful test completion.

## Start FastAPI

Use the locally verified command:

```powershell
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8001
```

Do not add --reload for the current local setup.

With --reload enabled, browser and PowerShell requests hung.
Removing --reload resolved the observed behavior.
The exact cause was not investigated.

After editing application code, stop the server with Ctrl+C and run the
startup command again.

Available URLs:

- Health: http://127.0.0.1:8001/health
- Swagger UI: http://127.0.0.1:8001/docs
- OpenAPI: http://127.0.0.1:8001/openapi.json

## Health check

In another PowerShell terminal:

```powershell
Invoke-RestMethod http://127.0.0.1:8001/health
```

Expected HTTP status: 200.

Expected JSON:

```json
{
  "status": "ok",
  "service": "forecasting-service"
}
```

This endpoint passed local verification.

It checks service liveness, not forecasting readiness.

## Generation endpoint

```text
POST /api/v1/forecasts/generate
```

From the service directory, submit the Step 2 fixture:

```powershell
curl.exe -i -X POST http://127.0.0.1:8001/api/v1/forecasts/generate `
  -H "Content-Type: application/json" `
  --data-binary "@tests/fixtures/step2-prepared-request.json"
```

A valid request returns:

```text
501 Not Implemented
```

Response structure:

```json
{
  "detail": {
    "code": "FORECASTING_NOT_IMPLEMENTED",
    "message": "Step 3.1 provides API contracts only; forecasting is not implemented.",
    "requestId": "<UUID copied from the submitted request>"
  }
}
```

The UUID above is a descriptive placeholder.

Invalid JSON or an invalid request contract returns HTTP 422.

The expected HTTP 501 behavior passed local verification.
No fabricated forecasting results are returned.

## Request contract

The request follows the existing Step 2 Java preparation DTOs:

- CamelCase JSON field names.
- Contract version "1.0".
- MMK currency.
- Three forecast months immediately after the forecast origin.
- Up to 120 calendar months of history.
- At least 36 observed food-price months.
- Explicit null values for missing food prices.
- External-factor history already mean-imputed by Spring Boot.
- Fractional conflict-event values permitted after imputation.
- Forecast origin anchored to the latest observed food-price month.

Python validates the prepared request without fetching data from the
database or repeating external-factor imputation.

The request fixture is an actual output of the Step 2 preparation service
using controlled repository test data. It is not a production database
export.

## Approved response contract

The existing Java ForecastResponse field names and nesting are retained.

The shared status enum retains PREPARED, RUNNING, SUCCESS, and FAILED.
Completed Python responses will use SUCCESS or FAILED.

A successful response must contain:

- Matching request identifiers and selection fields.
- Exactly the three requested forecast months, in chronological order.
- Predictions for food price, rainfall, conflict events, and exchange rate.
- Model descriptions for all four series.
- errorMessage: null.

All predictions must be finite.

| Prediction | Constraint |
| --- | --- |
| Food price | Strictly positive |
| Exchange rate | Strictly positive |
| Rainfall | Nonnegative |
| Conflict events | Nonnegative |

Conflict-event predictions may be fractional.

A failed forecasting response must contain:

- status: FAILED
- forecasts: []
- models: null
- A nonblank errorMessage

Model parameters remain a mapping of string keys to string values.

The Step 3.1 HTTP 501 envelope is separate from this completed-forecast
response contract.

Implementation alignment:
The earlier response DTO mirror permitted zero for every prediction field.
Before enabling successful responses, align response validation and
exported schemas with the approved strictly-positive rules for food prices
and exchange rates. This README update does not alter implementation files.

## Decimal serialization

Use app.wire.dumps() or DecimalJSONResponse when serializing contract
models for the wire.

Pydantic's default Decimal JSON serialization produces strings.
The service's wire helpers preserve measurements as numeric JSON values.

Java-compatible UTC timestamps are serialized with Z.

## Contract documentation

Export the documentation:

```powershell
.\.venv\Scripts\python.exe tools/export-contracts.py
```

Generated files:

```text
contracts/request.schema.json
contracts/proposed-response.schema.json
contracts/openapi.json
```

Contract export passed local verification.

The response schema filename retains its original "proposed-response"
name. Response semantics are now approved, but the exported file reflects
the model implementation at export time.

The future HTTP 200 schema in OpenAPI does not indicate that forecasts
are currently generated.

## Java–Python compatibility

Java–Python round-trip verification passed locally for:

- The prepared Step 2 request.
- The Java failed-response DTO example.

To regenerate Python wire output for another verification run:

```powershell
.\.venv\Scripts\python.exe tools/export-contracts.py .contract-check
```

Then use the supplied VerifyPythonRoundTrip.java helper and the previously
provided compilation and execution commands.

These checks do not require a Python database connection.

## Service structure

```text
forecasting-service/
├── app/
│   ├── __init__.py
│   ├── main.py
│   ├── models.py
│   ├── routes.py
│   └── wire.py
├── tests/
│   ├── conftest.py
│   ├── test_api.py
│   ├── test_contracts.py
│   └── fixtures/
│       ├── step2-prepared-request.json
│       ├── java-failed-response.json
│       └── PROVENANCE.md
├── tools/
│   ├── ExportStep2Fixture.java
│   ├── VerifyPythonRoundTrip.java
│   ├── export-step2-fixture.ps1
│   └── export-contracts.py
├── contracts/
│   ├── request.schema.json
│   ├── proposed-response.schema.json
│   └── openapi.json
├── .venv/                     # Local environment; do not commit
├── .gitignore
├── pyproject.toml
├── requirements.txt
├── requirements-dev.txt
├── requirements-lock.txt
├── README.md
└── VALIDATION.md
```

## Architecture and scope

The approved architecture remains one request with two future stages:

1. Forecast the three external factors.
2. Forecast food prices using those external-factor forecasts.

Python must not connect directly to PostgreSQL.
Spring Boot retains data preparation and persistence ownership.

Step 3.1 does not implement:

- SARIMA, ARIMA, or ARIMAX.
- Forecast generation.
- Backtesting.
- Forecast persistence.
- Spring Boot forecasting HTTP integration.
- Forecast-run lifecycle orchestration.

Step 3.1 is completed and locally verified.
Do not begin Step 3.2 until separately approved.
# Monitoring backend — first demo

Java 21 / Spring Boot / Spring Data JPA / PostgreSQL. Existing package structure and Region, Market, Food entities are preserved. OAuth2 and mail dependencies remain present; the three read-only monitoring endpoints are public for this demo.

## Run from IntelliJ

Keep your existing `DB_PASSWORD` environment variable. PostgreSQL database defaults to `food_price_forecasting` on localhost:5432 with username `postgres`. Optional overrides: `DB_URL`, `DB_USERNAME`.

Add these environment variables to the Spring Boot run configuration (values need no surrounding quotes in IntelliJ's environment-variable editor):

```text
WFP_IMPORT_ENABLED=true
WFP_MARKETS_CSV=C:/Users/thidahtun/OneDrive - Cal State Fullerton/Desktop/597 Project/Data/wfp_markets_mmr.csv
WFP_PRICES_CSV=C:/Users/thidahtun/OneDrive - Cal State Fullerton/Desktop/597 Project/Data/wfp_food_prices_mmr.csv
```

Run `FoodPriceForecastingApplication`. Wait for `CSV import complete` and `Monitoring rebuilt` in the logs. Hibernate uses the existing `ddl-auto=update` setting. Import can stay enabled because identical observations are skipped; set it to false to skip reading the CSVs on later starts. Derived regional prices and spike flags are rebuilt transactionally on startup so threshold changes take effect after restart.

1. `GET http://localhost:8080/api/regions` — find the generated ID for Kachin or another region.
2. `GET http://localhost:8080/api/foods` — WFP commodity IDs: rice 145, palm oil 62, pulses 163, local onions 324, local eggs 430.
3. `GET http://localhost:8080/api/monitoring?regionId=<returned-region-id>&foodId=145`

The monitoring response is a chronological JSON array with `month` (YYYY-MM), `representativePrice`, `unit`, `percentageChange`, and `spike`. Valid region/food pairs without observations return an empty array; unknown IDs return 404; invalid or missing parameters return 400. Same-month records with different units are separate, ordered by unit.

## Demo calculation choices

`RepresentativePriceCalculator` contains the **temporary arithmetic-mean implementation**. It weights each raw observation equally. This is a demo implementation choice, **not a finalized research or design rule**. Change this isolated service if the research requires a median, equal weighting by market, or another estimator.

Grouping is strictly region + WFP commodity ID + calendar month + source unit. No unit conversion or cross-commodity averaging occurs. CSV ingestion accepts the five named commodities only and requires actual retail MMK prices, matching the supplied dataset. Other price bases are rejected explicitly, never mixed. Admin1 maps to Region; source market and commodity IDs remain unchanged. Eggs use `10 pcs`; palm oil uses `L`.

Spike percentage = `(current - previous) / previous * 100`, comparing consecutive calendar months within the same region, commodity and unit. A percentage **greater than or equal to** the configured threshold is a spike. First observations, gaps, and zero previous prices have null percentageChange and false spike. Calculations are stored to six decimal places.

`application.properties` sets `monitoring.spike-threshold-percent=${SPIKE_THRESHOLD_PERCENT:20}`. Edit the property or set the environment variable, then restart. The service does not hard-code 20.

The importer is transactional and has a database uniqueness constraint on market + commodity + date + unit + currency + price type + price flag. Identical repeated observations are skipped; conflicting prices for the same identity fail the import instead of silently replacing history. Invalid data fail startup with a diagnostic. Do not run multiple importing application instances against the same demo database concurrently.

## Build and tests

```text
./mvnw.cmd verify
```

Tests use H2 in PostgreSQL compatibility mode only in test scope; the actual application still requires PostgreSQL. Tests cover quoted CSV fields, IDs, duplicate imports, unit separation, aggregation, spike boundaries, gaps, zero denominators, API response/error handling and anonymous access.

Optional test against the supplied real files (PowerShell):

```powershell
./mvnw.cmd '-Dwfp.realData=true' '-Dwfp.markets=C:/Users/thidahtun/OneDrive - Cal State Fullerton/Desktop/597 Project/Data/wfp_markets_mmr.csv' '-Dwfp.prices=C:/Users/thidahtun/OneDrive - Cal State Fullerton/Desktop/597 Project/Data/wfp_food_prices_mmr.csv' verify
```

The real-file test checks the monitoring response through Spring MockMvc after importing and aggregating the real data. It exercises the real Spring MVC and security layers in process, without opening a server socket. This does not replace your final PostgreSQL verification in IntelliJ.

No forecasting, FastAPI, ARIMAX, authentication flow, watchlists, notifications, Docker, deployment or frontend is implemented.

# Monitoring backend — first demo

Java 21 / Spring Boot / Spring Data JPA / PostgreSQL. Existing package structure and Region, Market, Food entities are preserved. OAuth2 and mail dependencies remain present; the three read-only monitoring endpoints are public for this demo.

## Run from IntelliJ

Run `FoodPriceForecastingApplication`. Wait for `CSV import complete` and `Monitoring rebuilt` in the logs. Hibernate uses the existing `ddl-auto=update` setting. 

Grouping is strictly region + WFP commodity ID + calendar month + source unit. 
`application.properties` sets `monitoring.spike-threshold-percent=${SPIKE_THRESHOLD_PERCENT:20}`. e + unit + currency + price type + price flag. Identical repeated observations are skipped; conflicting prices for the same identity fail the import instead of silently replacing history. Invalid data fail startup with a diagnostic. Do not run multiple importing application instances against the same demo database concurrently.


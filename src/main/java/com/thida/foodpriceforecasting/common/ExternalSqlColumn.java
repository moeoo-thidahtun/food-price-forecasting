package com.thida.foodpriceforecasting.common;

public enum ExternalSqlColumn {
    REGION_ID("region_id"),
    REGION_NAME("region_name"),
    SOURCE("source"),
    SOURCE_REGION_CODE("source_region_code"),
    SOURCE_CODE("source_code"),
    ADMIN1_PCODE("admin1_pcode"),
    ADMIN1_NAME("admin1_name"),
    ADMIN2_PCODE("admin2_pcode"),
    ADMIN2_NAME("admin2_name"),
    OBSERVATION_MONTH("observation_month"),
    EVENTS("events"),
    FATALITIES("fatalities"),
    TOTAL_EVENTS("total_events"),
    TOTAL_FATALITIES("total_fatalities"),
    OBSERVATION_DATE("observation_date"),
    RAINFALL_MM("rainfall_mm"),
    VERSION("version"),
    TOTAL_RAINFALL_MM("total_rainfall_mm"),
    GEO_ID("geo_id"),
    ADM1_NAME("adm1_name"),
    ADM2_NAME("adm2_name"),
    MARKET_NAME("market_name"),
    EXCHANGE_RATE_UNOFFICIAL("exchange_rate_unofficial"),
    AVERAGE_EXCHANGE_RATE("average_exchange_rate");

    private final String columnName;

    ExternalSqlColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }
}

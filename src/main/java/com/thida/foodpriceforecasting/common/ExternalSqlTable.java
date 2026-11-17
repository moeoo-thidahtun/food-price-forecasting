package com.thida.foodpriceforecasting.common;

public enum ExternalSqlTable {
    REGION("region"),
    REGION_SOURCE_MAPPING("region_source_mapping"),
    CONFLICT_OBSERVATION("conflict_observation"),
    REGIONAL_MONTHLY_CONFLICT("regional_monthly_conflict"),
    RAINFALL_OBSERVATION("rainfall_observation"),
    REGIONAL_MONTHLY_RAINFALL("regional_monthly_rainfall"),
    EXCHANGE_RATE_OBSERVATION("exchange_rate_observation"),
    REGIONAL_MONTHLY_EXCHANGE_RATE("regional_monthly_exchange_rate"),
    STAGE("ext_stage"),
    AFFECTED("ext_affected"),
    COMPLETE_RAIN("ext_complete_rain");

    private final String tableName;

    ExternalSqlTable(String tableName) {
        this.tableName = tableName;
    }

    public String getTableName() {
        return tableName;
    }
}

package com.thida.foodpriceforecasting.common;

public enum RtfxCsvColumn {
    ISO3("ISO3"),
    GEO_ID("geo_id"),
    ADM1_NAME("adm1_name"),
    ADM2_NAME("adm2_name"),
    MARKET_NAME("mkt_name"),
    PRICE_DATE("price_date"),
    CURRENCY("currency"),
    EXCHANGE_RATE_UNOFFICIAL("exchange_rate_unofficial");

    private final String columnName;

    RtfxCsvColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }
}

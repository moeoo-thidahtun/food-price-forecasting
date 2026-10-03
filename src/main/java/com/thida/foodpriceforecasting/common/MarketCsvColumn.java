package com.thida.foodpriceforecasting.common;

public enum MarketCsvColumn {
    MARKET_ID("market_id"),
    MARKET("market"),
    ADMIN1("admin1"),
    ADMIN2("admin2"),
    LATITUDE("latitude"),
    LONGITUDE("longitude");

    private final String columnName;
    MarketCsvColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }
}

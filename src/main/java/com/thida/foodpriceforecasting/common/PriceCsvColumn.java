package com.thida.foodpriceforecasting.common;

public enum PriceCsvColumn {
    DATE("date"),
    ADMIN1("admin1"),
    MARKET_ID("market_id"),
    COMMODITY("commodity"),
    COMMODITY_ID("commodity_id"),
    CATEGORY("category"),
    UNIT("unit"),
    PRICE_FLAG("priceflag"),
    PRICE_TYPE("pricetype"),
    CURRENCY("currency"),
    PRICE("price");

    private final String columnName;
    PriceCsvColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }

}

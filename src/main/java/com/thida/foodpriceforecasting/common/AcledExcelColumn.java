package com.thida.foodpriceforecasting.common;

public enum AcledExcelColumn {
    ISO3("ISO3"),
    ADMIN1("Admin1"),
    ADMIN1_PCODE("Admin1 Pcode"),
    ADMIN2("Admin2"),
    ADMIN2_PCODE("Admin2 Pcode"),
    MONTH("Month"),
    YEAR("Year"),
    EVENTS("Events"),
    FATALITIES("Fatalities");

    private final String columnName;

    AcledExcelColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }
}

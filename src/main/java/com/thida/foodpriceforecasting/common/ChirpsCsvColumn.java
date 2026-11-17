package com.thida.foodpriceforecasting.common;

public enum ChirpsCsvColumn {
    DATE("date"),
    ADM_LEVEL("adm_level"),
    PCODE("PCODE"),
    RFH("rfh"),
    VERSION("version");

    private final String columnName;

    ChirpsCsvColumn(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnName() {
        return columnName;
    }
}

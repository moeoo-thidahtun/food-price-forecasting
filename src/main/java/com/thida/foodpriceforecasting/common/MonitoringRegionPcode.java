package com.thida.foodpriceforecasting.common;

public enum MonitoringRegionPcode {
    KACHIN("MMR001", "Kachin"),
    KAYAH("MMR002", "Kayah"),
    KAYIN("MMR003", "Kayin"),
    CHIN("MMR004", "Chin"),
    SAGAING("MMR005", "Sagaing"),
    TANINTHARYI("MMR006", "Tanintharyi"),
    BAGO_EAST("MMR007", "Bago (East)"),
    MAGWAY("MMR009", "Magway"),
    MANDALAY("MMR010", "Mandalay"),
    MON("MMR011", "Mon"),
    RAKHINE("MMR012", "Rakhine"),
    YANGON("MMR013", "Yangon"),
    SHAN_SOUTH("MMR014", "Shan (South)"),
    SHAN_NORTH("MMR015", "Shan (North)"),
    SHAN_EAST("MMR016", "Shan (East)");

    private final String pcode;
    private final String regionName;

    MonitoringRegionPcode(String pcode, String regionName) {
        this.pcode = pcode;
        this.regionName = regionName;
    }

    public String getPcode() {
        return pcode;
    }

    public String getRegionName() {
        return regionName;
    }
}

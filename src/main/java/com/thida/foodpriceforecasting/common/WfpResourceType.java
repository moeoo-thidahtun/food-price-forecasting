package com.thida.foodpriceforecasting.common;

public enum WfpResourceType {
    MARKETS("markets"),
    FOOD_PRICES("food-prices");

    private final String storageFolder;

    WfpResourceType(String storageFolder) {
        this.storageFolder = storageFolder;
    }

    public String getStorageFolder() {
        return storageFolder;
    }
}

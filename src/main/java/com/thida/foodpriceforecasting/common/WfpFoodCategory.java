package com.thida.foodpriceforecasting.common;

public enum WfpFoodCategory {
    RICE("Rice (low quality)", "Rice"),
    COOKING_OIL("Oil (palm)","Cooking Oil"),
    BEANS("Pulses","Beans"),
    ONIONS("Onions (local)", "Onions"),
    EGGS("Eggs (local)","Eggs");

    private final String commodityName;
    private final String categoryName;

    WfpFoodCategory(String commodityName, String categoryName) {
        this.commodityName = commodityName;
        this.categoryName = categoryName;
    }
    public String getCommodityName() {
        return commodityName;
    }
    public String getCategoryName() {
        return categoryName;
    }

    public static boolean containsCommodity(String commodityName) {
        for (WfpFoodCategory category : WfpFoodCategory.values()) {
            if (category.getCommodityName().equals(commodityName)) {
                return true;
            }
        }
        return false;
    }

    public static String getCategory(String commodityName) {
        for (WfpFoodCategory category : WfpFoodCategory.values()) {
            if (category.getCommodityName().equals(commodityName)) {
                return category.getCategoryName();
            }
        }
        return null;
    }
}

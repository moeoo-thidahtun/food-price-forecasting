package com.thida.foodpriceforecasting.common;

public final class Constants {
    public static final String ACCEPTED_PRICE_FLAG = "actual";
    public static final String ACCEPTED_PRICE_TYPE = "Retail";
    public static final String ACCEPTED_CURRENCY= "MMK";
    public static final int FORECAST_MAX_TRAINING_MONTHS = 120;
    public static final int FORECAST_MIN_OBSERVED_MONTHS = 36;
    public static final int FORECAST_HORIZON = 3;
    public static final String FORECAST_CONTRACT_VERSION = "1.0";
    public static final int MAX_ATTEMPTS = 3;
    public static final int FORECAST_FINGERPRINT_LENGTH = 64;
}

package com.thida.foodpriceforecasting.exception;

public class ForecastClientException extends RuntimeException{
    private static final long serialVersionUID = 1L;

    private final boolean retryable;

    public ForecastClientException(
            String message,
            boolean retryable,
            Throwable cause
    ) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}

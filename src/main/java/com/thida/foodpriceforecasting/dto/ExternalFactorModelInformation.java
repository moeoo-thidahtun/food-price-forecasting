package com.thida.foodpriceforecasting.dto;

public record ExternalFactorModelInformation(
        ForecastModelDetails rainfall,
        ForecastModelDetails conflict,
        ForecastModelDetails exchangeRate
) {

    public ExternalFactorModelInformation {
        validateModel(rainfall);
        validateModel(conflict);
        validateModel(exchangeRate);
    }

    private static void validateModel(ForecastModelDetails model) {
        if (model == null
                || model.modelName() == null
                || model.modelName().isBlank()
                || model.parameters() == null
                || model.parameters().isEmpty()) {
            throw new IllegalArgumentException(
                    "Each external model requires a nonblank name "
                            + "and nonempty parameters");
        }

        for (var parameter : model.parameters().entrySet()) {
            if (parameter.getKey() == null
                    || parameter.getKey().isBlank()
                    || parameter.getValue() == null
                    || parameter.getValue().isBlank()) {
                throw new IllegalArgumentException(
                        "External model parameter names and values "
                                + "must be nonblank");
            }
        }
    }
}

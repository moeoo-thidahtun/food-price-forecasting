"""Version 1.0 contracts using the existing Java JSON field names."""

from datetime import date
from decimal import Decimal
from enum import Enum
from typing import Annotated, Literal
from uuid import UUID

from pydantic import (
    AfterValidator,
    AwareDatetime,
    BaseModel,
    BeforeValidator,
    ConfigDict,
    Field,
    WithJsonSchema,
    model_validator,
)


def json_number(value):
    if isinstance(value, (str, bool)):
        raise ValueError("measurement must be a JSON number")
    return value


def month_start(value: date) -> date:
    if value.day != 1:
        raise ValueError("month must be a first-of-month date")
    return value


Month = Annotated[date, AfterValidator(month_start)]

Nonnegative = Annotated[
    Decimal,
    BeforeValidator(json_number),
    Field(ge=0, allow_inf_nan=False),
    WithJsonSchema({"type": "number", "minimum": 0}),
]

Positive = Annotated[
    Decimal,
    BeforeValidator(json_number),
    Field(gt=0, allow_inf_nan=False),
    WithJsonSchema({"type": "number", "exclusiveMinimum": 0}),
]

Count = Annotated[int, Field(ge=0, strict=True)]

Identifier = Annotated[
    int,
    Field(gt=0, le=9223372036854775807, strict=True),
]

Text = Annotated[str, Field(min_length=1, pattern=r"\S")]


class ContractModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ExternalFactorPreparationDiagnostics(ContractModel):
    observedCount: Annotated[int, Field(gt=0, strict=True)]
    imputedCount: Count
    observedMean: Nonnegative


class ForecastHistoryMonth(ContractModel):
    month: Month
    foodPrice: Positive | None
    rainfallMm: Nonnegative
    conflictEvents: Nonnegative
    exchangeRate: Positive


class ForecastPreparationDiagnostics(ContractModel):
    trainingStartMonth: Month
    trainingEndMonth: Month
    calendarMonthCount: Annotated[
        int, Field(ge=36, le=120, strict=True)
    ]
    observedFoodPriceCount: Annotated[
        int, Field(ge=36, le=120, strict=True)
    ]
    missingFoodPriceCount: Count
    longestConsecutiveMissingGap: Count
    latestObservedFoodPriceMonth: Month
    dataAgeMonths: Count
    rainfall: ExternalFactorPreparationDiagnostics
    conflict: ExternalFactorPreparationDiagnostics
    exchangeRate: ExternalFactorPreparationDiagnostics


def add_months(value: date, count: int) -> date:
    index = value.year * 12 + value.month - 1 + count
    return date(index // 12, index % 12 + 1, 1)


class ForecastPreparationRequest(ContractModel):
    requestId: UUID
    contractVersion: Literal["1.0"]
    regionId: Identifier
    foodId: Identifier
    unit: Text
    currency: Literal["MMK"]
    preparedAt: AwareDatetime
    forecastOrigin: Month
    horizon: Annotated[Literal[3], BeforeValidator(json_number)]
    forecastMonths: Annotated[
        list[Month], Field(min_length=3, max_length=3)
    ]
    history: Annotated[
        list[ForecastHistoryMonth],
        Field(min_length=36, max_length=120),
    ]
    diagnostics: ForecastPreparationDiagnostics

    @model_validator(mode="after")
    def consistent_calendar(self):
        diagnostics = self.diagnostics
        month_count = len(self.history)

        expected_months = [
            add_months(diagnostics.trainingStartMonth, index)
            for index in range(month_count)
        ]

        if [row.month for row in self.history] != expected_months:
            raise ValueError(
                "history must be a continuous chronological monthly calendar"
            )

        if not (
                self.history[-1].month
                == diagnostics.trainingEndMonth
                == diagnostics.latestObservedFoodPriceMonth
                == self.forecastOrigin
        ):
            raise ValueError(
                "training end, latest observed month and origin must agree"
            )

        if self.history[-1].foodPrice is None:
            raise ValueError(
                "forecast origin must contain an observed food price"
            )

        if self.forecastMonths != [
            add_months(self.forecastOrigin, step)
            for step in (1, 2, 3)
        ]:
            raise ValueError(
                "forecastMonths must be the three months after forecastOrigin"
            )

        observed_count = sum(
            row.foodPrice is not None for row in self.history
        )

        current_gap = 0
        longest_gap = 0

        for row in self.history:
            current_gap = (
                current_gap + 1 if row.foodPrice is None else 0
            )
            longest_gap = max(longest_gap, current_gap)

        supplied_counts = (
            diagnostics.calendarMonthCount,
            diagnostics.observedFoodPriceCount,
            diagnostics.missingFoodPriceCount,
            diagnostics.longestConsecutiveMissingGap,
        )

        actual_counts = (
            month_count,
            observed_count,
            month_count - observed_count,
            longest_gap,
        )

        if supplied_counts != actual_counts:
            raise ValueError(
                "food-price diagnostics do not match history"
            )

        for factor in (
                diagnostics.rainfall,
                diagnostics.conflict,
                diagnostics.exchangeRate,
        ):
            if factor.observedCount + factor.imputedCount != month_count:
                raise ValueError(
                    "external factor counts must equal calendarMonthCount"
                )

        if diagnostics.exchangeRate.observedMean <= 0:
            raise ValueError(
                "exchange-rate observed mean must be positive"
            )

        # Java supplies dataAgeMonths using its preparation clock.
        return self


class ForecastRunStatus(str, Enum):
    SUCCESS = "SUCCESS"
    FAILED = "FAILED"


class ForecastModelDetails(ContractModel):
    modelName: Text
    parameters: dict[str, str]


class ForecastModelInformation(ContractModel):
    foodPrice: ForecastModelDetails
    rainfall: ForecastModelDetails
    conflict: ForecastModelDetails
    exchangeRate: ForecastModelDetails


class ForecastMonthPrediction(ContractModel):
    month: Month
    foodPrice: Positive
    rainfallMm: Nonnegative
    conflictEvents: Nonnegative
    exchangeRate: Positive


class ForecastResponse(ContractModel):
    # Include the status-dependent structure in exported JSON schemas.
    model_config = ConfigDict(
        extra="forbid",
        json_schema_extra={
            "allOf": [
                {
                    "if": {
                        "properties": {
                            "status": {"const": "SUCCESS"}
                        },
                        "required": ["status"],
                    },
                    "then": {
                        "properties": {
                            "forecasts": {
                                "minItems": 3,
                                "maxItems": 3,
                            },
                            "models": {"type": "object"},
                            "errorMessage": {"type": "null"},
                        }
                    },
                    "else": {
                        "properties": {
                            "forecasts": {"maxItems": 0},
                            "models": {"type": "null"},
                            "errorMessage": {
                                "type": "string",
                                "minLength": 1,
                                "pattern": r"\S",
                            },
                        }
                    },
                }
            ]
        },
    )

    requestId: UUID
    contractVersion: Literal["1.0"]
    regionId: Identifier
    foodId: Identifier
    unit: Text
    currency: Literal["MMK"]
    forecastOrigin: Month
    horizon: Literal[3]
    status: ForecastRunStatus
    generatedAt: AwareDatetime
    forecasts: Annotated[
        list[ForecastMonthPrediction],
        Field(max_length=3),
    ]
    models: ForecastModelInformation | None
    errorMessage: str | None

    @model_validator(mode="after")
    def validate_completed_response(self):
        if self.status == ForecastRunStatus.SUCCESS:
            expected_months = [
                add_months(self.forecastOrigin, step)
                for step in (1, 2, 3)
            ]

            if [
                prediction.month for prediction in self.forecasts
            ] != expected_months:
                raise ValueError(
                    "SUCCESS must contain exactly the three months "
                    "after forecastOrigin, in chronological order"
                )

            if self.models is None:
                raise ValueError(
                    "SUCCESS must contain all four model descriptions"
                )

            if self.errorMessage is not None:
                raise ValueError(
                    "SUCCESS must have a null errorMessage"
                )

        else:
            if self.forecasts:
                raise ValueError(
                    "FAILED must contain an empty forecasts array"
                )

            if self.models is not None:
                raise ValueError(
                    "FAILED must have null models"
                )

            if (
                    self.errorMessage is None
                    or not self.errorMessage.strip()
            ):
                raise ValueError(
                    "FAILED must contain a nonblank errorMessage"
                )

        return self


class HealthResponse(ContractModel):
    status: Literal["ok"]
    service: Literal["forecasting-service"]


class NotImplementedDetail(ContractModel):
    code: Literal["FORECASTING_NOT_IMPLEMENTED"]
    message: str
    requestId: UUID


class NotImplementedResponse(ContractModel):
    detail: NotImplementedDetail

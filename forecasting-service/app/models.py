"""Version 1.0 wire models matching the Step 2 Java records.
Field names use the Java camelCase spelling.
no model execution exists yet.
"""

from datetime import date
from decimal import Decimal
from enum import Enum
from typing import Annotated, Literal
from uuid import UUID

from pydantic import (
    AfterValidator, AwareDatetime, BaseModel, BeforeValidator, ConfigDict,
    Field, WithJsonSchema, model_validator,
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
    Decimal, BeforeValidator(json_number), Field(ge=0, allow_inf_nan=False),
    WithJsonSchema({"type": "number", "minimum": 0}),
]
Positive = Annotated[
    Decimal, BeforeValidator(json_number), Field(gt=0, allow_inf_nan=False),
    WithJsonSchema({"type": "number", "exclusiveMinimum": 0}),
]
Count = Annotated[int, Field(ge=0, strict=True)]
Identifier = Annotated[int, Field(gt=0, le=9223372036854775807, strict=True)]
Text = Annotated[str, Field(min_length=1, pattern=r"\S")]


class ContractModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ExternalFactorPreparationDiagnostics(ContractModel):
    observedCount: Annotated[int, Field(gt=0, strict=True)]
    imputedCount: Count
    observedMean: Nonnegative


class ForecastHistoryMonth(ContractModel):
    month: Month
    foodPrice: Positive | None  # Required key; explicit null is preserved.
    rainfallMm: Nonnegative
    conflictEvents: Nonnegative  # Imputed event counts may be fractional.
    exchangeRate: Positive


class ForecastPreparationDiagnostics(ContractModel):
    trainingStartMonth: Month
    trainingEndMonth: Month
    calendarMonthCount: Annotated[int, Field(ge=36, le=120, strict=True)]
    observedFoodPriceCount: Annotated[int, Field(ge=36, le=120, strict=True)]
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
    forecastMonths: Annotated[list[Month], Field(min_length=3, max_length=3)]
    history: Annotated[list[ForecastHistoryMonth], Field(min_length=36, max_length=120)]
    diagnostics: ForecastPreparationDiagnostics

    @model_validator(mode="after")
    def consistent_calendar(self):
        d = self.diagnostics
        n = len(self.history)
        expected = [add_months(d.trainingStartMonth, i) for i in range(n)]
        if [row.month for row in self.history] != expected:
            raise ValueError("history must be a continuous chronological monthly calendar")
        if not (self.history[-1].month == d.trainingEndMonth
                == d.latestObservedFoodPriceMonth == self.forecastOrigin):
            raise ValueError("training end, latest observed month and origin must agree")
        if self.history[-1].foodPrice is None:
            raise ValueError("forecast origin must contain an observed food price")
        if self.forecastMonths != [add_months(self.forecastOrigin, i) for i in (1, 2, 3)]:
            raise ValueError("forecastMonths must be the three months after forecastOrigin")
        observed = sum(row.foodPrice is not None for row in self.history)
        gap = longest = 0
        for row in self.history:
            gap = gap + 1 if row.foodPrice is None else 0
            longest = max(longest, gap)
        if (d.calendarMonthCount, d.observedFoodPriceCount, d.missingFoodPriceCount,
            d.longestConsecutiveMissingGap) != (n, observed, n - observed, longest):
            raise ValueError("food-price diagnostics do not match history")
        for factor in (d.rainfall, d.conflict, d.exchangeRate):
            if factor.observedCount + factor.imputedCount != n:
                raise ValueError("external factor counts must equal calendarMonthCount")
        if d.exchangeRate.observedMean <= 0:
            raise ValueError("exchange-rate observed mean must be positive")
        # dataAgeMonths is supplied by Java's preparation clock/timezone.
        # Do not recompute it against the Python server's current time.
        return self


class ForecastRunStatus(str, Enum):
    PREPARED = "PREPARED"
    RUNNING = "RUNNING"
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
    foodPrice: Nonnegative
    rainfallMm: Nonnegative
    conflictEvents: Nonnegative
    exchangeRate: Nonnegative


class ForecastResponse(ContractModel):
    """Proposed DTO mirror; no success response is generated in Step 3.1."""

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
    forecasts: list[ForecastMonthPrediction]
    models: ForecastModelInformation | None
    errorMessage: str | None


class HealthResponse(ContractModel):
    status: Literal["ok"]
    service: Literal["forecasting-service"]


class NotImplementedDetail(ContractModel):
    code: Literal["FORECASTING_NOT_IMPLEMENTED"]
    message: str
    requestId: UUID


class NotImplementedResponse(ContractModel):
    detail: NotImplementedDetail

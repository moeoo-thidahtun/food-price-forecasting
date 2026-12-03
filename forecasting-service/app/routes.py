from fastapi import APIRouter

from app.forecast_service import generate_forecast
from app.models import (
    ForecastPreparationRequest,
    ForecastResponse,
    HealthResponse,
)
from app.wire import DecimalJSONResponse, DecimalRoute

router = APIRouter(route_class=DecimalRoute)

@router.get(
    "/health",
    response_model=HealthResponse,
    tags=["health"],
)
def health():
    return HealthResponse(
        status="ok",
        service="forecasting-service",
    )

@router.post(
    "/api/v1/forecasts/generate",
    response_model=ForecastResponse,
    response_class=DecimalJSONResponse,
    status_code=200,
    description=(
            "Process one validated request through external-factor "
            "forecasting followed by ARIMAX food-price forecasting. "
            "Returns HTTP 200 with SUCCESS or FAILED. "
            "Invalid request bodies return HTTP 422."
    ),
    tags=["forecasts"],
)

def generate(request: ForecastPreparationRequest):
    result = generate_forecast(request)

    return DecimalJSONResponse(
        status_code=200,
        content=result,
    )

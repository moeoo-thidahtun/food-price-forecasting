from fastapi import APIRouter

from app.models import (
    ForecastPreparationRequest, ForecastResponse, HealthResponse,
    NotImplementedDetail, NotImplementedResponse,
)
from app.wire import DecimalJSONResponse, DecimalRoute

router = APIRouter(route_class=DecimalRoute)


@router.get("/health", response_model=HealthResponse, tags=["health"])
def health():
    return HealthResponse(status="ok", service="forecasting-service")


@router.post(
    "/api/v1/forecasts/generate",
    response_model=ForecastResponse,
    responses={501: {"model": NotImplementedResponse,
                     "description": "Contract validated; forecasting not implemented"}},
    description=("Step 3.1 validates the Step 2 request and always returns HTTP 501. "
                 "The documented 200 response is proposed for future implementation."),
    tags=["forecasts"],
)
def generate(request: ForecastPreparationRequest):
    # Future: forecast external factors, then the target using those forecasts,
    # within this same request. Spring Boot retains all persistence ownership.
    result = NotImplementedResponse(detail=NotImplementedDetail(
        code="FORECASTING_NOT_IMPLEMENTED",
        message="Step 3.1 provides API contracts only; forecasting is not implemented.",
        requestId=request.requestId,
    ))
    return DecimalJSONResponse(status_code=501, content=result)

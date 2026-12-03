from fastapi import FastAPI
from app.routes import router

app = FastAPI(
    title="Food Price Forecasting Service",
    version="0.1.0",
    description=(
        "One forecasting request with two sequential stages: "
        "external-factor forecasting and ARIMAX food-price forecasting."
    ),
)

app.include_router(router)

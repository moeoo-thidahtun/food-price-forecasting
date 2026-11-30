from fastapi import FastAPI

from app.routes import router

app = FastAPI(
    title="Food Price Forecasting Service",
    version="0.1.0",
    description="Step 3.1: API setup and contracts. Forecasting is not implemented.",
)
app.include_router(router)

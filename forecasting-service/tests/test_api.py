import pytest

from app.models import ForecastPreparationRequest
from app.wire import dumps

PATH = "/api/v1/forecasts/generate"


def post(client, value):
    return client.post(PATH, content=dumps(value), headers={"Content-Type": "application/json"})


def test_health(client):
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok", "service": "forecasting-service"}


def test_actual_java_request_returns_501_without_predictions(client, prepared_text, prepared):
    response = client.post(PATH, content=prepared_text,
                           headers={"Content-Type": "application/json"})
    assert response.status_code == 501
    assert response.json() == {"detail": {
        "code": "FORECASTING_NOT_IMPLEMENTED",
        "message": "Step 3.1 provides API contracts only; forecasting is not implemented.",
        "requestId": prepared["requestId"],
    }}
    assert "forecasts" not in response.json()


def test_endpoint_receives_unrounded_decimals(client, prepared_text):
    original = ForecastPreparationRequest.consistent_calendar
    seen = []

    def capture(self):
        seen.append(self.history[0].exchangeRate)
        return original(self)

    # A temporary dependency captures the already validated endpoint argument.
    from fastapi import Depends
    from app.main import app
    from app.wire import DecimalRoute
    from fastapi import APIRouter
    router = APIRouter(route_class=DecimalRoute)

    def inspect(request: ForecastPreparationRequest):
        capture(request)

    @router.post("/contract-test", dependencies=[Depends(inspect)])
    def probe():
        return {"ok": True}

    before = list(app.router.routes)
    try:
        app.include_router(router)
        response = client.post("/contract-test", content=prepared_text,
                               headers={"Content-Type": "application/json"})
        assert response.status_code == 200
        assert str(seen[0]) == "2000.12345678901234567890123456789"
    finally:
        app.router.routes[:] = before
        app.openapi_schema = None


@pytest.mark.parametrize("field,value", [
    ("contractVersion", "2.0"), ("regionId", 0), ("foodId", True),
    ("currency", "USD"), ("horizon", 6), ("unit", " "),
    ("preparedAt", "2026-11-22T20:00:00"),
    ("forecastOrigin", "2026-10-02"),
])
def test_invalid_top_level_contract_is_422(client, prepared, field, value):
    prepared[field] = value
    assert post(client, prepared).status_code == 422


@pytest.mark.parametrize("value", [-1, None, "10", True])
def test_invalid_external_measurement_is_422(client, prepared, value):
    prepared["history"][0]["rainfallMm"] = value
    assert post(client, prepared).status_code == 422


def test_missing_required_nullable_target_is_422(client, prepared):
    del prepared["history"][12]["foodPrice"]
    assert post(client, prepared).status_code == 422


def test_unknown_fields_are_422(client, prepared):
    prepared["history"][0]["unexpected"] = 1
    assert post(client, prepared).status_code == 422


@pytest.mark.parametrize("body", ["{", "null", "[]", "", '{"rainfallMm":NaN}'])
def test_malformed_or_wrong_body_is_422(client, body):
    assert client.post(PATH, content=body,
                       headers={"Content-Type": "application/json"}).status_code == 422


def test_openapi_exposes_request_proposed_response_and_stub(client):
    schema = client.get("/openapi.json").json()
    operation = schema["paths"][PATH]["post"]
    assert operation["requestBody"]["content"]["application/json"]["schema"]["$ref"].endswith(
        "/ForecastPreparationRequest")
    assert {"200", "422", "501"} <= operation["responses"].keys()
    assert schema["components"]["schemas"]["ForecastHistoryMonth"]["properties"]["exchangeRate"]["type"] == "number"

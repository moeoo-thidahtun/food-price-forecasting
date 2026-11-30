from pathlib import Path

import pytest
import simplejson
from fastapi.testclient import TestClient

from app.main import app

FIXTURES = Path(__file__).parent / "fixtures"


@pytest.fixture
def prepared_text():
    return (FIXTURES / "step2-prepared-request.json").read_text(encoding="utf-8")


@pytest.fixture
def prepared(prepared_text):
    return simplejson.loads(prepared_text, use_decimal=True)


@pytest.fixture
def client():
    with TestClient(app) as test_client:
        yield test_client

"""Keep Java BigDecimal values as JSON numbers without float rounding.
Pydantic's default Decimal JSON output is a string.
Use dumps()/DecimalJSONResponse for wire output,
rather than BaseModel.model_dump_json().
"""

from datetime import date, datetime, timezone
from uuid import UUID

import simplejson
from fastapi import Request
from fastapi.routing import APIRoute
from pydantic import BaseModel
from starlette.responses import JSONResponse


def encode_special(value):
    if isinstance(value, datetime):
        return value.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
    if isinstance(value, date):
        return value.isoformat()
    if isinstance(value, UUID):
        return str(value)
    raise TypeError(f"Cannot serialize {type(value).__name__}")


def dumps(value) -> str:
    if isinstance(value, BaseModel):
        value = value.model_dump(mode="python")
    return simplejson.dumps(value, use_decimal=True, allow_nan=False,
                            default=encode_special, separators=(",", ":"))


class DecimalRequest(Request):
    async def json(self):
        if not hasattr(self, "_json"):
            # The standard decoder rounds decimal fractions through binary float.
            # FastAPI treats JSONDecodeError as an invalid-body HTTP 422 response.
            try:
                self._json = simplejson.loads(await self.body(), use_decimal=True)
            except simplejson.JSONDecodeError as exc:
                import json
                raise json.JSONDecodeError(exc.msg, exc.doc, exc.pos) from exc
        return self._json


class DecimalRoute(APIRoute):
    def get_route_handler(self):
        handler = super().get_route_handler()

        async def decimal_handler(request: Request):
            return await handler(DecimalRequest(request.scope, request.receive))

        return decimal_handler


class DecimalJSONResponse(JSONResponse):
    def render(self, content) -> bytes:
        return dumps(content).encode("utf-8")

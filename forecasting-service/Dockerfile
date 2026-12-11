FROM python:3.12-slim-bookworm

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

WORKDIR /app

# Install the existing pinned runtime dependencies.
# Require wheels to avoid compiling scientific packages inside the image.
COPY requirements.txt ./

RUN python -m pip install \
    --no-cache-dir \
    --only-binary=:all: \
    -r requirements.txt

# Run the forecasting service as a non-root user.
RUN groupadd --system app \
    && useradd --system --gid app --create-home app

COPY --chown=app:app app/ ./app/

USER app

EXPOSE 8001

CMD ["python", "-m", "uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8001", "--http", "h11", "--workers", "1"]

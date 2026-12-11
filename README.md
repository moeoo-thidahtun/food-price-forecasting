# Monitoring and Forecasting System for Staple Food Price Spikes in Myanmar

## 1. Project Overview

This project is developed as a master's capstone project to monitor and forecast staple food prices in Myanmar. The main purpose of this system is to help users understand historical food price changes, identify price spikes, and view possible food prices for the next three months.

The system also considers three external factors that may affect food prices: rainfall, conflict events, and exchange rates.

## 2. System Features

### Food Price Monitoring

- Automatically collects historical food price data from WFP through the Humanitarian Data Exchange (HDX).
- Monitors food prices across 15 regions in Myanmar based on available WFP data.
- Calculates monthly representative food prices for each region and food item.
- Detects price spikes by comparing consecutive monthly prices.
- Uses a configurable price spike threshold with a default value of 20%.
- Stores historical food prices and monitoring results in PostgreSQL.

### External Factor Data Collection

The system collects and processes three external factors:

- Rainfall data from CHIRPS.
- Conflict event data from ACLED.
- Exchange rate data from the World Bank.

The collected data is aggregated into monthly regional data and used as input for food price forecasting. The original downloaded files are also stored for future reference.

### Food Price Forecasting

- Forecasts food prices for the next three months after the latest available actual food price month.
- Uses up to ten years of historical data for model training.
- Requires at least three years of observed food price data to generate forecasts.
- Uses SARIMA to forecast rainfall.
- Uses ARIMA to forecast conflict events and exchange rates.
- Uses ARIMAX to forecast food prices based on historical prices and predicted external factors.
- Stores forecasting results and execution history in PostgreSQL.
- Avoids generating duplicate forecasts for the same forecasting inputs.

### Interactive Dashboard

The dashboard allows users to:

- Select a region and food item.
- View historical monthly food prices.
- Select a time range of one year, five years, ten years, or all available data.
- View historical and predicted food prices in a line chart.
- Identify historical food price spikes.
- View monthly food prices and price spike status in a table with pagination.
- View predicted food prices, rainfall, conflict events, and exchange rates for the next three months.
- View historical food prices even when forecasting results are unavailable.

### Automated Data Collection and Forecasting

The system uses Spring Boot schedulers to check for updated datasets daily. When new food price data becomes available, the system processes the data and generates new forecasts for eligible food price series.

The data collection processes are managed independently so that a failure in one data source does not stop the other data collection processes.

## 3. Technologies Used

| Component | Technology |
|---|---|
| Backend | Java 21, Spring Boot |
| Frontend | React, Vite |
| Forecasting Service | Python 3.12, FastAPI |
| Forecasting Models | statsmodels, pandas, NumPy, ARIMAX, ARIMA, SARIMA |
| Database | PostgreSQL |
| Database Access | Spring Data JPA, Hibernate |
| Web Server | Nginx |
| Build Tools | Maven, npm |
| Containerization | Docker, Docker Compose |
| Version Control | Git, GitHub |

## 4. System Architecture

The system consists of four main components:

- **React:** Provides the user interface for monitoring and forecasting.
- **Spring Boot:** Handles data collection, data processing, spike detection, forecasting requests, and REST APIs.
- **Python FastAPI:** Performs external factor forecasting and food price forecasting.
- **PostgreSQL:** Stores historical data, monitoring results, forecasting results, and import history.

Spring Boot communicates with FastAPI through REST APIs. FastAPI receives historical data from Spring Boot and returns the forecasting results. Spring Boot is responsible for database access and storing the results.

React communicates with Spring Boot to retrieve and display monitoring and forecasting results.

## 5. Data Sources

| Data | Source |
|---|---|
| Historical Food Prices | WFP / Humanitarian Data Exchange (HDX) |
| Rainfall | CHIRPS |
| Conflict Events | ACLED |
| Exchange Rates | World Bank |

- WFP: https://data.humdata.org/dataset/wfp-food-prices-for-myanmar
- HDX: https://data.humdata.org/
- ACLED: https://acleddata.com/
- CHIRPS: https://www.chc.ucsb.edu/data/chirps
- World Bank: https://www.worldbank.org/

## 6. Project Structure

```text
food-price-forecasting/
├── src/
│   ├── main/
│   └── test/
├── forecasting-service/
├── frontend/
├── Dockerfile
├── .dockerignore
├── compose.yaml
├── .env.example
├── .gitignore
├── pom.xml
└── README.md
```

- `src/` contains the Spring Boot backend and Java tests.
- `forecasting-service/` contains the Python forecasting service and tests.
- `frontend/` contains the React dashboard.
- `compose.yaml` contains the Docker Compose configuration.

## 7. Docker Deployment

The system is containerized using Docker and deployed in a local environment using Docker Compose.

There are four Docker containers:

- PostgreSQL
- Spring Boot
- Python FastAPI
- React with Nginx

The containers communicate through an internal Docker network. Nginx serves the React application and forwards API requests to Spring Boot.

Two persistent Docker volumes are used:

- `postgres_data` stores PostgreSQL database files.
- `raw_data` stores the downloaded raw dataset files.

These volumes allow the data to be preserved when containers are stopped or recreated.

### Prerequisites

- Docker Desktop or Docker Engine
- Docker Compose

### Environment Configuration

Create a `.env` file in the project root directory using `.env.example` as a template.

Configure the PostgreSQL username, password, and frontend port.

The actual `.env` file is excluded from Git to protect database credentials.

### Build Docker Images

Run the following command from the project root directory:

```bash
docker compose --profile app build
```

### Start PostgreSQL

```bash
docker compose up -d postgres
```

The current Docker configuration uses an existing database schema. Restore the PostgreSQL database backup before starting the application containers. Existing raw dataset files should also be migrated to the Docker raw data volume, and stored file locations should match the container paths.

The database backup and downloaded raw dataset files are not included in this repository.

### Start the Application

After preparing the database and raw dataset files, run:

```bash
docker compose --profile app up -d
```

### Check Container Status

```bash
docker compose ps
```

### Access the Dashboard

Open the following URL in a web browser:

http://localhost:8081

### Stop the Application

```bash
docker compose --profile app down
```

The database and raw dataset files are preserved in the Docker volumes. Do not remove the volumes unless the stored data is no longer needed.

## 8. Testing and Evaluation

Unit tests and integration tests were implemented for Spring Boot and Python FastAPI. Historical backtesting was performed to evaluate forecasting accuracy using MAPE and compare the results with baseline forecasting methods. The system was also tested in both local development and Docker environments.

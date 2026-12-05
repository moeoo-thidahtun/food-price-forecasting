package com.thida.foodpriceforecasting.entity;

/*
modelMetadata will hold serialized JSON for the food-price model and the
three external-factor models. Using a text column follows the existing project’s
approach to flexible metadata without adding a Hibernate JSON dependency.
dataAgeMonths records the age at preparation time. A future dashboard must
calculate current age from forecastOrigin when deciding how to present
an older run.
 */

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(
        name = "forecast_result",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_forecast_result_run_month",
                columnNames = {"forecast_run_id", "forecast_month"})
)
@Check(constraints =
        "extract(day from forecast_month) = 1"
                + " and predicted_food_price > 0"
                + " and lower(cast(predicted_food_price as varchar))"
                + " not in ('nan','infinity','-infinity')"
                + " and predicted_rainfall_mm >= 0"
                + " and lower(cast(predicted_rainfall_mm as varchar))"
                + " not in ('nan','infinity','-infinity')"
                + " and predicted_conflict_events >= 0"
                + " and lower(cast(predicted_conflict_events as varchar))"
                + " not in ('nan','infinity','-infinity')"
                + " and predicted_exchange_rate > 0"
                + " and lower(cast(predicted_exchange_rate as varchar))"
                + " not in ('nan','infinity','-infinity')")
@Getter
@Setter
@NoArgsConstructor
public class ForecastResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "forecast_result_id")
    private Long forecastResultId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "forecast_run_id", nullable = false)
    private ForecastRun forecastRun;

    @Column(name = "forecast_month", nullable = false)
    private LocalDate forecastMonth;

    @Column(
            name = "predicted_food_price",
            nullable = false,
            columnDefinition = "numeric")
    private BigDecimal predictedFoodPrice;

    @Column(
            name = "predicted_rainfall_mm",
            nullable = false,
            columnDefinition = "numeric")
    private BigDecimal predictedRainfallMm;

    @Column(
            name = "predicted_conflict_events",
            nullable = false,
            columnDefinition = "numeric")
    private BigDecimal predictedConflictEvents;

    @Column(
            name = "predicted_exchange_rate",
            nullable = false,
            columnDefinition = "numeric")
    private BigDecimal predictedExchangeRate;
}

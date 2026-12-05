package com.thida.foodpriceforecasting.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(
        name = "external_factor_forecast",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_external_factor_forecast_owner_month",
                columnNames = {"owner_run_id", "forecast_month"})
)
@Check(constraints =
        "extract(day from forecast_month) = 1"
                + " and predicted_rainfall_mm >= 0"
                + " and predicted_conflict_events >= 0"
                + " and predicted_exchange_rate > 0"
                + " and lower(cast(predicted_rainfall_mm as varchar))"
                + " not in ('nan','infinity','-infinity')"
                + " and lower(cast(predicted_conflict_events as varchar))"
                + " not in ('nan','infinity','-infinity')"
                + " and lower(cast(predicted_exchange_rate as varchar))"
                + " not in ('nan','infinity','-infinity')")
@Getter
@Setter
@NoArgsConstructor
public class ExternalFactorForecast {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "external_factor_forecast_id")
    private Long externalFactorForecastId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "owner_run_id",
            nullable = false,
            foreignKey = @ForeignKey(
                    name = "fk_external_factor_forecast_owner"))
    private ForecastRun ownerRun;

    @Column(name = "forecast_month", nullable = false)
    private LocalDate forecastMonth;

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


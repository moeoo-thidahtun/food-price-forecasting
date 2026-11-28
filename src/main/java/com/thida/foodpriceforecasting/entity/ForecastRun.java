package com.thida.foodpriceforecasting.entity;

/*
requestId identifies a logical request. A retry can reuse that identifier,
while a new forecast after a data revision can have its own run.
 */

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(
        name = "forecast_run",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_forecast_run_request",
                columnNames = "request_id"
        ),
        indexes = @Index(
                name = "ix_forecast_run_selection",
                columnList = "region_id, food_id, unit, created_at"
        )
)
@Check(constraints =
        "horizon = " + Constants.FORECAST_HORIZON
                + " and data_age_months >= 0"
                + " and training_start_month <= training_end_month"
                + " and training_start_month >= "
                + "(training_end_month - interval '"
                + (Constants.FORECAST_MAX_TRAINING_MONTHS - 1)
                + " months')::date"
                + " and forecast_origin = training_end_month"
                + " and extract(day from training_start_month) = 1"
                + " and extract(day from training_end_month) = 1"
                + " and extract(day from forecast_origin) = 1"
                + " and status in ('PREPARED', 'RUNNING', 'SUCCESS', 'FAILED')")
@Getter
@Setter
@NoArgsConstructor
public class ForecastRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "forecast_run_id")
    private Long forecastRunId;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "region_id", nullable = false)
    private Region region;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "food_id", nullable = false)
    private Food food;

    @Column(nullable = false)
    private String unit;

    @Column(name = "training_start_month", nullable = false)
    private LocalDate trainingStartMonth;

    @Column(name = "training_end_month", nullable = false)
    private LocalDate trainingEndMonth;

    @Column(name = "forecast_origin", nullable = false)
    private LocalDate forecastOrigin;

    @Column(name = "prepared_at", nullable = false)
    private Instant preparedAt;

    @Column(name = "data_age_months", nullable = false)
    private int dataAgeMonths;

    @Column(nullable = false)
    private int horizon;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ForecastRunStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "model_name")
    private String modelName;

    @Column(name = "model_metadata", columnDefinition = "text")
    private String modelMetadata;
}

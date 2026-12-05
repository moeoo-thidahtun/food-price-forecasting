package com.thida.foodpriceforecasting.entity;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/*
Each execution attempt receives its own request ID and row.
Automatic retries retain the same retryGroupId.
Legacy records may have null fingerprint and retry-group fields.
 */
@Entity
@Table(
        name = "forecast_run",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_forecast_run_request",
                        columnNames = "request_id"),
                @UniqueConstraint(
                        name = "uk_forecast_retry_group_attempt",
                        columnNames = {"retry_group_id", "attempt_number"})
        },
        indexes = @Index(
                name = "ix_forecast_run_selection",
                columnList = "region_id, food_id, unit, created_at")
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
                + " and status in ('PREPARED','RUNNING','SUCCESS','FAILED')"
                + " and attempt_number between 1 and 3"
                + " and (retry_group_id is null or "
                + "(input_fingerprint is not null and model_revision is not null))"
                + " and (next_retry_at is null or "
                + "(status = 'FAILED' and retryable = true"
                + " and failed_at is not null and attempt_number < 3"
                + " and next_retry_at >= failed_at))")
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

    @Column(
            name = "input_fingerprint",
            length = Constants.FORECAST_FINGERPRINT_LENGTH)
    private String inputFingerprint;

    @Column(name = "model_revision", length = 80)
    private String modelRevision;

    @Column(name = "retry_group_id")
    private UUID retryGroupId;

    @ColumnDefault("1")
    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber = 1;

    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean retryable;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(
            name = "external_input_fingerprint",
            length = Constants.FORECAST_FINGERPRINT_LENGTH)
    private String externalInputFingerprint;

    /*
    A successful owner references itself.
    A compatible reused run references that same owner.
    Legacy runs may retain null.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "external_forecast_run_id",
            foreignKey = @ForeignKey(
                    name = "fk_forecast_run_external_owner"))
    private ForecastRun externalForecastRun;
}

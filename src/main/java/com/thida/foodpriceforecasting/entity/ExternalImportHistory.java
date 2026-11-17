package com.thida.foodpriceforecasting.entity;

import com.thida.foodpriceforecasting.external.ExternalSource;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "external_import_history", indexes =
@Index(name = "ix_external_import_last_success", columnList = "source, success, id"))
@Getter
@Setter
@NoArgsConstructor
public class ExternalImportHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ExternalSource.Id source;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "dataset_id")
    private String datasetId;

    @Column(name = "resource_id")
    private String resourceId;

    @Column(name = "release_date")
    private LocalDate releaseDate;

    @Column(name = "source_revision", columnDefinition = "text")
    private String sourceRevision;

    @Column
    private String filename;

    @Column(name = "archive_location", columnDefinition = "text")
    private String archiveLocation;

    @Column(name = "sha256_checksum", length = 64)
    private String sha256;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    @Column(nullable = false)
    private boolean success;

    @Column(name = "observation_count")
    private Long observationCount;

    @Column(name = "aggregate_count")
    private Long aggregateCount;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;
}

package com.thida.foodpriceforecasting.entity;

import com.thida.foodpriceforecasting.common.WfpImportStatus;
import com.thida.foodpriceforecasting.common.WfpResourceType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "wfp_import_history",
        indexes = @Index(
                name = "idx_wfp_import_success_lookup",
                columnList =
                        "dataset_id,resource_type,status,imported_at"
        )
)
@Getter
@Setter
@NoArgsConstructor
public class WfpImportHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(name = "dataset_id", nullable = false)
    private String datasetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 30)
    private WfpResourceType resourceType;

    @Column(name = "resource_id", nullable = false)
    private String resourceId;

    @Column(name = "hash", columnDefinition = "text")
    private String hash;

    @Column(name = "last_modified", columnDefinition = "text")
    private String lastModified;

    @Column(name = "imported_at")
    private Instant importedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WfpImportStatus status;

    @Column(name = "storage_location", columnDefinition = "text")
    private String storageLocation;

    @Column(name = "sha256_checksum", length = 64)
    private String sha256Checksum;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    @Column(name = "new_observation_count")
    private Integer newObservationCount;

    @Column(name = "updated_observation_count")
    private Integer updatedObservationCount;

}

package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.common.WfpImportStatus;
import com.thida.foodpriceforecasting.common.WfpResourceType;
import com.thida.foodpriceforecasting.entity.WfpImportHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface WfpImportHistoryRepository
        extends JpaRepository<WfpImportHistory, Long>{
    Optional<WfpImportHistory>
    findFirstByDatasetIdAndResourceTypeAndStatusOrderByImportedAtDescIdDesc(
            String datasetId,
            WfpResourceType resourceType,
            WfpImportStatus status
    );
}

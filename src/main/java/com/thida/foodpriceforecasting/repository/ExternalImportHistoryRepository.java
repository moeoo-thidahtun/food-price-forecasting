package com.thida.foodpriceforecasting.repository;

import com.thida.foodpriceforecasting.entity.ExternalImportHistory;
import com.thida.foodpriceforecasting.external.ExternalSource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ExternalImportHistoryRepository extends JpaRepository<ExternalImportHistory, Long> {
    Optional<ExternalImportHistory> findFirstBySourceAndSuccessTrueOrderByIdDesc(ExternalSource.Id source);
}

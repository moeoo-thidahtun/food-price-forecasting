package com.thida.foodpriceforecasting.dto;

import java.util.UUID;

public record WfpPipelineResult(
        UUID runId,
        int importedResources,
        int newObservations,
        int updatedObservations,
        int monthlyRecords) {
}

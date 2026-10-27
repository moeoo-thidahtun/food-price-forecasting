package com.thida.foodpriceforecasting.dto;

import java.util.List;
import java.util.UUID;

public record WfpCollectionResult(
        UUID runId,
        String datasetId,
        List<WfpResourceCollectionResult> resources,
        boolean failed,
        String message
) {
}

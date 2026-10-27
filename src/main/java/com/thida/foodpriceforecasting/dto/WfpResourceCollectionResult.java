package com.thida.foodpriceforecasting.dto;

import com.thida.foodpriceforecasting.common.WfpCollectionStatus;
import com.thida.foodpriceforecasting.common.WfpResourceType;

public record WfpResourceCollectionResult(
        WfpResourceType resourceType,
        WfpCollectionStatus status,
        HdxResource resource,
        StoredRawFile storedFile,
        String message
) {
}

package com.thida.foodpriceforecasting.dto;

public record StoredRawFile(
        String storageLocation,
        long byteCount,
        String sha256Checksum
) {
}

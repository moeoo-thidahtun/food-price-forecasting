package com.thida.foodpriceforecasting.storage;

import com.thida.foodpriceforecasting.common.WfpResourceType;
import com.thida.foodpriceforecasting.dto.HdxResource;
import com.thida.foodpriceforecasting.dto.StoredRawFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

public interface RawDatasetStorage {
    StoredRawFile archive(
            WfpResourceType resourceType,
            HdxResource resource,
            InputStream content
    ) throws IOException;

    Path resolveForImport(StoredRawFile file)
            throws IOException;
}

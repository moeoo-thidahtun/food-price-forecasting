package com.thida.foodpriceforecasting.client;

import com.thida.foodpriceforecasting.dto.HdxDataset;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;

public interface HdxClient {
    HdxDataset fetchDataset(String datasetId)
            throws IOException, InterruptedException;

    // The caller must close the returned stream.
    InputStream openDownload(URI downloadUrl)
            throws IOException, InterruptedException;
}

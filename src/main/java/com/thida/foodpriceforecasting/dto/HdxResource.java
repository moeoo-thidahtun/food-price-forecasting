package com.thida.foodpriceforecasting.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HdxResource(
        String id,
        String name,
        String format,

        @JsonProperty("download_url")
        String downloadUrl,

        String url,

        @JsonProperty("last_modified")
        String lastModified,

        String hash,
        Long size
) {
}

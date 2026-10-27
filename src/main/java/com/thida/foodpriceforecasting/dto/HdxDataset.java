package com.thida.foodpriceforecasting.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HdxDataset(String id, List<HdxResource> resources) {
}

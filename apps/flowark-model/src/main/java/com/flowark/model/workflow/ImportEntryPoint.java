package com.flowark.model.workflow;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.flowark.model.enums.HttpMethod;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportEntryPoint(
        String system,
        HttpMethod method,
        String endpoint) {
}

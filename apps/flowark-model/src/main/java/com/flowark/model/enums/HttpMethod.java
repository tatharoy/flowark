package com.flowark.model.enums;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "HTTP method of a workflow entry point.")
public enum HttpMethod {
    GET, POST, PUT, DELETE, PATCH
}

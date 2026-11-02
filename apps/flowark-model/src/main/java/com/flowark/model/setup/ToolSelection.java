package com.flowark.model.setup;

import com.flowark.model.enums.ToolVendor;
import com.flowark.model.validation.ValidHttpUrl;
import jakarta.validation.constraints.Size;

public record ToolSelection(
        @Size(max = 100) String name,
        ToolVendor vendor,
        @Size(max = 1000) @ValidHttpUrl String baseUrl) {
}

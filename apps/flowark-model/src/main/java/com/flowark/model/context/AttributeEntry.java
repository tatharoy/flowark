package com.flowark.model.context;

import com.flowark.model.enums.ToolCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Typed attribute entries. Each entry names a tool (toolId or tool) or a tool type "
        + "and carries the fields that tool should search with. An entry needs at least one "
        + "field or a tool. With neither toolId nor type its fields are a base that any "
        + "tool can use.")
public record AttributeEntry(
        @Schema(description = "Optional tool type (logging, apm, metrics, tracing, other) these fields are for. "
                + "When a tool is also given it must have the same category.")
        ToolCategory type,
        @Schema(description = "Tool these fields are for. An entry with only a toolId (no fields) binds the "
                + "tool.",
                example = "1")
        Long toolId,
        @Schema(description = "Tool name (alternative to toolId).",
                example = "Splunk")
        @Size(max = 255) String tool,
        @Schema(description = "The fields; may be empty when a tool is given.")
        @Size(max = 200) @Valid List<AttributeField> fields) {
}

package com.flowark.model.enums;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Result shape of an investigation. A: identifier plus a workflow and/or system, "
        + "one deep link per system. B: identifier only, one aggregated search link. C: "
        + "workflow and/or system only, a health table with no identifier.")
public enum InvestigationResultMode {
    A, B, C
}

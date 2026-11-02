package com.flowark.model.workflow;

import java.util.List;

public record LogHintsRequest(
        String topic,
        String consumerGroup,
        List<LogParam> params,
        List<LogHeader> headers) {
}

package com.flowark.model.workflow;

import java.util.List;

public record ResponseSpec(
        List<Integer> successCodes,
        List<Integer> errorCodes,
        List<String> responseFields) {
}

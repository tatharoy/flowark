package com.flowark.model.investigation;


public record MissingLink(
        Long systemId,
        String systemName,
        String reason) {
}

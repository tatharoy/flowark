package com.flowark.api.service;

import com.flowark.model.common.PageResponse;
import java.util.function.Function;
import org.springframework.data.domain.Page;

final class Pages {

    private Pages() {
    }

    static <E, D> PageResponse<D> of(Page<E> page, Function<E, D> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(), page.getTotalElements(),
                page.getTotalPages(), page.getNumber(), page.getSize());
    }
}

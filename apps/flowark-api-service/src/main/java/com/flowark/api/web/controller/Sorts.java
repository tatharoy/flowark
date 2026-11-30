package com.flowark.api.web.controller;

import com.flowark.api.web.exception.BadRequestException;
import java.util.Set;
import org.springframework.data.domain.Pageable;

/** Only whitelisted properties may be sorted on, so clients cannot probe the entity model or trigger 500s. */
final class Sorts {

    private Sorts() {
    }

    static Pageable allow(Pageable pageable, Set<String> allowed) {
        pageable.getSort().forEach(order -> {
            if (!allowed.contains(order.getProperty())) {
                throw new BadRequestException("Cannot sort by '" + order.getProperty() + "'; allowed: "
                        + String.join(", ", allowed.stream().sorted().toList()));
            }
        });
        return pageable;
    }
}

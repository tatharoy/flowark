package com.flowark.api.config.doc;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares which error statuses an endpoint can return; they are documented with the shared error body. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Errors {

    /** HTTP status codes (400, 404, 409, 413, 503). 500 is always documented. */
    int[] value();
}

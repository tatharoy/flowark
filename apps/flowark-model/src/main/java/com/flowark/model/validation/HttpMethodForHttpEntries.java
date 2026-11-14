package com.flowark.model.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Class-level constraint for an entry point: an http entry (or one without a type, which means http) needs an HTTP
 * method, and every other entry type must not have one.
 */
@Documented
@Constraint(validatedBy = HttpMethodForHttpEntriesValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface HttpMethodForHttpEntries {

    String message() default "an http entry point needs a method; other entry types must not have one";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

package com.flowark.model.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Class-level constraint for records: at least one of the named components must be non-null and non-blank. */
@Documented
@Constraint(validatedBy = AtLeastOneOfValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AtLeastOneOf {

    String[] value();

    String message() default "at least one of the following must be provided: {value}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

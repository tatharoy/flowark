package com.flowark.model.validation;

import com.flowark.model.enums.EntryType;
import com.flowark.model.workflow.EntryPoint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class HttpMethodForHttpEntriesValidator implements ConstraintValidator<HttpMethodForHttpEntries, EntryPoint> {

    @Override
    public boolean isValid(EntryPoint value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        boolean http = value.type() == null || value.type() == EntryType.HTTP;
        return http == (value.method() != null);
    }
}

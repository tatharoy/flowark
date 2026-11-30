package com.flowark.model.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public class AtLeastOneOfValidator implements ConstraintValidator<AtLeastOneOf, Record> {

    private Set<String> names;

    @Override
    public void initialize(AtLeastOneOf annotation) {
        this.names = Arrays.stream(annotation.value()).collect(Collectors.toSet());
    }

    @Override
    public boolean isValid(Record value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        for (RecordComponent component : value.getClass().getRecordComponents()) {
            if (names.contains(component.getName()) && isPresent(read(component, value))) {
                return true;
            }
        }
        return false;
    }

    private static Object read(RecordComponent component, Record value) {
        try {
            return component.getAccessor().invoke(value);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("Cannot read record component " + component.getName(), e);
        }
    }

    private static boolean isPresent(Object candidate) {
        if (candidate == null) {
            return false;
        }
        return !(candidate instanceof CharSequence text) || !text.toString().isBlank();
    }
}

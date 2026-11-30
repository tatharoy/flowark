package com.flowark.model.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

public class ValidHttpUrlValidator implements ConstraintValidator<ValidHttpUrl, String> {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[a-zA-Z0-9_]+}}");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String candidate = PLACEHOLDER.matcher(value).replaceAll("x");
        if (candidate.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            return false;
        }
        try {
            URI uri = new URI(candidate.replace("[", "%5B").replace("]", "%5D").replace("|", "%7C")
                    .replace("{", "%7B").replace("}", "%7D").replace("\"", "%22").replace("'", "%27")
                    .replace("^", "%5E").replace("`", "%60").replace("<", "%3C").replace(">", "%3E"));
            String scheme = uri.getScheme();
            return scheme != null
                    && ("http".equals(scheme.toLowerCase(Locale.ROOT)) || "https".equals(scheme.toLowerCase(Locale.ROOT)))
                    && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}

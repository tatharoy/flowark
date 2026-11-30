package com.flowark.api.config;

import com.flowark.model.enums.AttributeRole;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final List<String> allowedOrigins;

    public WebConfig(@Value("${flowark.cors.allowed-origins}") List<String> allowedOrigins) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
    }

    /** Query parameters use the lowercase wire values of the model enums, like JSON bodies do. */
    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, AttributeRole.class,
                text -> AttributeRole.valueOf(text.trim().toUpperCase(Locale.ROOT)));
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins.toArray(new String[0]))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE")
                .allowedHeaders("Content-Type", "Accept")
                .exposedHeaders("X-Request-Id")
                .maxAge(3600);
    }
}

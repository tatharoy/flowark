package com.flowark.api.config;

import com.flowark.linking.DialectRegistry;
import com.flowark.linking.LinkBuilder;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the link engine: the dialects shipped by flowark-dialects plus an optional folder of extra dialect files. */
@Configuration
public class LinkingConfig {

    @Bean
    public DialectRegistry dialectRegistry(@Value("${flowark.linking.dialects-dir:${FLOWARK_DIALECTS_DIR:}}") String dir) {
        return DialectRegistry.load(dir == null || dir.isBlank() ? null : Path.of(dir));
    }

    @Bean
    public LinkBuilder linkBuilder(DialectRegistry registry) {
        return new LinkBuilder(registry);
    }
}

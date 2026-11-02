package com.flowark.api.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI flowarkOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Flowark API")
                .description("Distributed data-flow investigation platform (links-only MVP)")
                .version("v1"));
    }
}

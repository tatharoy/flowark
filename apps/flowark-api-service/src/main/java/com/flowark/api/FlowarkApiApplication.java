package com.flowark.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SuppressWarnings("checkstyle:HideUtilityClassConstructor") // Spring needs a non-private constructor
@SpringBootApplication
public class FlowarkApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(FlowarkApiApplication.class, args);
    }
}

package com.flowark.api.config;

import java.time.Clock;
import java.util.concurrent.Executors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wiring for the agent-driven Investigate: its properties and a clock that tests can replace. */
@Configuration
@EnableConfigurationProperties(AgentProperties.class)
public class AgentConfig {

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** Runs the questions off the request thread; each run streams for as long as it takes. Tests run inline. */
    @Bean
    public AskExecutor askExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor()::execute;
    }
}

package com.flowark.api.config;

import com.flowark.model.agent.AgentCommon.Connector;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the agent service is and how the API talks to it ({@code flowark.agent.*}). Without a URL the agent service is
 * "not configured" and Investigate answers with the links.
 *
 * @param url base URL of the agent service, for example http://flowark-agent:8090; blank means not configured
 * @param callbackBaseUrl base URL the agent service uses to call the Flowark tools back
 * @param tokenTtl lifetime of a run token
 * @param connectTimeout time to reach the agent service
 * @param connectors how each tool can be read (transport and capabilities, never a secret, only a reference)
 */
@ConfigurationProperties(prefix = "flowark.agent")
public record AgentProperties(String url, String callbackBaseUrl, Duration tokenTtl, Duration connectTimeout,
                              List<Connector> connectors) {

    public AgentProperties {
        tokenTtl = tokenTtl == null ? Duration.ofMinutes(10) : tokenTtl;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout;
        callbackBaseUrl = callbackBaseUrl == null || callbackBaseUrl.isBlank()
                ? "http://localhost:8080" : callbackBaseUrl;
        connectors = connectors == null ? List.of() : List.copyOf(connectors);
    }

    public boolean configured() {
        return url != null && !url.isBlank();
    }
}

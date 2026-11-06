package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class SchemaIT extends AbstractApiIT {

    @Test
    void shouldServeTheProductDefinitionSchema() throws Exception {
        String body = mvc.perform(get("/api/v1/schemas/product-definition"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/schema+json"))
                .andReturn().getResponse().getContentAsString();
        JsonNode schema = mapper.readTree(body);
        assertThat(schema.get("$schema").asText()).contains("2020-12");
        assertThat(schema.get("$id").asText()).isEqualTo("urn:flowark:schema:product-definition:v1");
        assertThat(schema.get("$defs").has("platform")).isTrue();
        assertThat(schema.get("$defs").get("platform").get("properties").has("locations")).isTrue();
    }
}

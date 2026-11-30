package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class OnboardingIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/onboarding/prompts";

    @Test
    void shouldListTheTwoPromptsInTheOrderToRunThem() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].name", is("systems-discovery")))
                .andExpect(jsonPath("$[0].order", is(1)))
                .andExpect(jsonPath("$[0].runAfter").doesNotExist())
                .andExpect(jsonPath("$[1].name", is("workflows-discovery")))
                .andExpect(jsonPath("$[1].runAfter", is("systems-discovery")))
                .andExpect(jsonPath("$[1].copilotFileName", is("workflows-discovery.prompt.md")))
                .andExpect(jsonPath("$[1].skillFileName", is("flowark-workflows-discovery.zip")));
    }

    @Test
    void shouldDownloadAPromptForCopilotAsAnAttachment() throws Exception {
        String body = mvc.perform(get(BASE + "/systems-discovery/copilot")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("systems-discovery.prompt.md")))
                .andExpect(header().string("Content-Type", containsString("text/markdown")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).startsWith("---\nmode: agent\n");
        assertThat(body).contains("common-00-golden-rules").contains("Few-shot examples");
        long size = mapper.readTree(mvc.perform(get(BASE)).andReturn().getResponse().getContentAsString())
                .get(0).get("copilotBytes").asLong();
        assertThat((long) body.getBytes(StandardCharsets.UTF_8).length).isEqualTo(size);
    }

    @Test
    void shouldDownloadASkillAsAZipOfItsFolder() throws Exception {
        byte[] zip = mvc.perform(get(BASE + "/workflows-discovery/claude")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/zip")))
                .andExpect(header().string("Content-Disposition", containsString("flowark-workflows-discovery.zip")))
                .andReturn().getResponse().getContentAsByteArray();
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                files.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(files).containsKeys("flowark-workflows-discovery/SKILL.md",
                "flowark-workflows-discovery/references/common-00-golden-rules.md",
                "flowark-workflows-discovery/references/70-naming-and-grouping.md",
                "flowark-workflows-discovery/examples/10-shared-callee-no-duplicates/expected-workflows.json");
        assertThat(files.get("flowark-workflows-discovery/SKILL.md")).startsWith("---\nname: flowark-workflows-discovery");
        assertThat(files.keySet()).allMatch(name -> name.startsWith("flowark-workflows-discovery/"));
        assertThat(files.keySet().stream().filter(n -> n.contains("/examples/"))).hasSizeGreaterThan(30);
    }

    @Test
    void shouldAnswerNotFoundForAnUnknownPrompt() throws Exception {
        mvc.perform(get(BASE + "/nothing/copilot")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/nothing/claude")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", containsString("nothing")));
    }
}

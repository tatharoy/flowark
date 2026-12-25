package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class OnboardingIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/onboarding/prompts";
    private static final String PROMPT = BASE + "/product-discovery";

    @Test
    void shouldListTheOneProductDiscoveryPrompt() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name", is("product-discovery")))
                .andExpect(jsonPath("$[0].order", is(1)))
                .andExpect(jsonPath("$[0].runAfter").doesNotExist())
                .andExpect(jsonPath("$[0].copilotFileName", is("product-discovery.prompt.md")))
                .andExpect(jsonPath("$[0].skillFileName", is("flowark-product-discovery.zip")))
                .andExpect(jsonPath("$[0].cursorFileName", is("flowark-product-discovery.mdc")));
    }

    @Test
    void shouldDownloadThePromptForCopilotAsAnAttachment() throws Exception {
        String body = mvc.perform(get(PROMPT + "/copilot")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("product-discovery.prompt.md")))
                .andExpect(header().string("Content-Type", containsString("text/markdown")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).startsWith("---\nmode: agent\n");
        assertThat(body).contains("common-00-golden-rules").contains("Few-shot examples");
        assertThat((long) body.getBytes(StandardCharsets.UTF_8).length).isEqualTo(listed().get("copilotBytes").asLong());
    }

    @Test
    void shouldCoverPlatformsSystemsAndWorkflowsAndWriteOneFile() throws Exception {
        String body = mvc.perform(get(PROMPT + "/copilot")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        // both parts, under their published names, and the one output contract
        assertThat(body).contains("## systems-30-platform-detection").contains("## workflows-20-entry-points")
                .contains("## 90-output-contract").contains("flowark-product.json");
        // the parts' own protocols and contracts are replaced, and no rule is referred to by its unpublished name
        assertThat(body).doesNotContain("## systems-70-output-contract").doesNotContain("## workflows-80-output-contract")
                .doesNotContain("`50-boundary-and-naming`").doesNotContain("`70-naming-and-grouping`");
    }

    @Test
    void shouldDownloadThePromptAsACursorRule() throws Exception {
        String body = mvc.perform(get(PROMPT + "/cursor")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("flowark-product-discovery.mdc")))
                .andExpect(header().string("Content-Type", containsString("text/markdown")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).startsWith("---\ndescription: ").contains("alwaysApply: false")
                .contains("## 90-output-contract");
        assertThat((long) body.getBytes(StandardCharsets.UTF_8).length).isEqualTo(listed().get("cursorBytes").asLong());
    }

    @Test
    void shouldDownloadTheSkillAsAZipOfItsFolder() throws Exception {
        byte[] zip = mvc.perform(get(PROMPT + "/claude")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/zip")))
                .andExpect(header().string("Content-Disposition", containsString("flowark-product-discovery.zip")))
                .andReturn().getResponse().getContentAsByteArray();
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                files.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(files).containsKeys("flowark-product-discovery/SKILL.md",
                "flowark-product-discovery/references/common-00-golden-rules.md",
                "flowark-product-discovery/references/systems-50-boundary-and-naming.md",
                "flowark-product-discovery/references/workflows-70-naming-and-grouping.md",
                "flowark-product-discovery/references/90-output-contract.md",
                "flowark-product-discovery/examples/systems-01-spring-boot-eks-helm/expected-systems.json",
                "flowark-product-discovery/examples/workflows-10-shared-callee-no-duplicates/expected-workflows.json");
        assertThat(files.get("flowark-product-discovery/SKILL.md")).startsWith("---\nname: flowark-product-discovery");
        assertThat(files.keySet()).allMatch(name -> name.startsWith("flowark-product-discovery/"));
        assertThat(files.keySet().stream().filter(n -> n.contains("/examples/"))).hasSizeGreaterThan(60);
    }

    @Test
    void shouldAnswerNotFoundForAnUnknownPrompt() throws Exception {
        mvc.perform(get(BASE + "/nothing/copilot")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/nothing/cursor")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/nothing/claude")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", containsString("nothing")));
        // the two prompts this one replaced are gone
        mvc.perform(get(BASE + "/systems-discovery/copilot")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/workflows-discovery/claude")).andExpect(status().isNotFound());
    }

    private JsonNode listed() throws Exception {
        return mapper.readTree(mvc.perform(get(BASE)).andReturn().getResponse().getContentAsString()).get(0);
    }
}

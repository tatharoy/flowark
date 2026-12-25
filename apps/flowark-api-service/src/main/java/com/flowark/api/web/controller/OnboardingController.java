package com.flowark.api.web.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.onboarding.OnboardingPromptDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the onboarding prompts built from {@code onboarding/} (copied onto the classpath at build time, like the JSON
 * Schema), so people get the prompts that match the Flowark version they run.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/onboarding/prompts")
@Tag(name = "Onboarding")
public class OnboardingController {

    private static final String ROOT = "onboarding/";
    private static final MediaType MARKDOWN = MediaType.parseMediaType("text/markdown;charset=UTF-8");
    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");

    private final List<OnboardingPromptDto> prompts;
    private final Map<String, byte[]> skills = new ConcurrentHashMap<>();

    public OnboardingController(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource(ROOT + "index.json").getInputStream()) {
            List<OnboardingPromptDto> read = mapper.readValue(in, new TypeReference<List<OnboardingPromptDto>>() { });
            this.prompts = read.stream().sorted(Comparator.comparingInt(OnboardingPromptDto::order)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("The onboarding prompts are missing from the application", e);
        }
    }

    @GetMapping
    @Operation(operationId = "listOnboardingPrompts", summary = "List the onboarding prompts",
            description = "Returns the AI prompts that discover a product from its source repositories. There is "
                    + "one, `product-discovery`: it finds the platforms, systems, workflows and log fields in one "
                    + "run. It can be downloaded as a GitHub Copilot prompt file, a Claude skill or a Cursor rule. "
                    + "It reads the repositories through the GitHub MCP server (or a local clone) and writes one "
                    + "file, `flowark-product.json`, that is loaded in Setup step 1 or with "
                    + "`PUT /products/{productId}/configuration`.\n\nExample: `GET /api/v1/onboarding/prompts`")
    @Errors({})
    public List<OnboardingPromptDto> list() {
        log.info("list the onboarding prompts");
        log.debug("listed {} onboarding prompts", prompts.size());
        return prompts;
    }

    @GetMapping(value = "/{name}/copilot", produces = "text/markdown;charset=UTF-8")
    @Operation(operationId = "getOnboardingCopilotPrompt", summary = "Download a prompt for GitHub Copilot",
            description = "Returns one self-contained Copilot prompt file (frontmatter `mode: agent`, the rules and "
                    + "worked examples). Attach it in Copilot Chat on github.com, or save it as "
                    + "`.github/prompts/<name>.prompt.md` and run it from VS Code in agent mode with the GitHub MCP "
                    + "server enabled. The `name` comes from the list.\n\n"
                    + "Example: `GET /api/v1/onboarding/prompts/product-discovery/copilot`",
            responses = @ApiResponse(responseCode = "200", description = "The prompt file.",
                    content = @Content(mediaType = "text/markdown", schema = @Schema(type = "string"))))
    @Errors({404})
    public ResponseEntity<byte[]> copilot(@PathVariable String name) {
        log.info("get the Copilot onboarding prompt {}", LogText.safe(name));
        OnboardingPromptDto prompt = require(name);
        byte[] body = read(ROOT + "copilot/" + prompt.copilotFileName());
        log.debug("sent the Copilot onboarding prompt {} ({} bytes)", prompt.name(), body.length);
        return ResponseEntity.ok().contentType(MARKDOWN).header(HttpHeaders.CONTENT_DISPOSITION,
                        attachment(prompt.copilotFileName()))
                .body(body);
    }

    @GetMapping(value = "/{name}/cursor", produces = "text/markdown;charset=UTF-8")
    @Operation(operationId = "getOnboardingCursorRule", summary = "Download a prompt as a Cursor rule",
            description = "Returns one self-contained Cursor project rule (`.mdc`: frontmatter, the rules and worked "
                    + "examples). Save it under `.cursor/rules/` of the folder that holds the repositories, then in "
                    + "Cursor's Agent chat ask it to follow the rule for your product. The `name` comes from the "
                    + "list; a prompt without a Cursor form answers 404.\n\n"
                    + "Example: `GET /api/v1/onboarding/prompts/product-discovery/cursor`",
            responses = @ApiResponse(responseCode = "200", description = "The rule file.",
                    content = @Content(mediaType = "text/markdown", schema = @Schema(type = "string"))))
    @Errors({404})
    public ResponseEntity<byte[]> cursor(@PathVariable String name) {
        log.info("get the Cursor rule of onboarding prompt {}", LogText.safe(name));
        OnboardingPromptDto prompt = require(name);
        if (prompt.cursorFileName() == null) {
            throw ResourceNotFoundException.of("Cursor rule of onboarding prompt", name);
        }
        byte[] body = read(ROOT + "cursor/" + prompt.cursorFileName());
        log.debug("sent the Cursor rule of onboarding prompt {} ({} bytes)", prompt.name(), body.length);
        return ResponseEntity.ok().contentType(MARKDOWN).header(HttpHeaders.CONTENT_DISPOSITION,
                        attachment(prompt.cursorFileName()))
                .body(body);
    }

    @GetMapping(value = "/{name}/claude", produces = "application/zip")
    @Operation(operationId = "getOnboardingClaudeSkill", summary = "Download a prompt as a Claude skill",
            description = "Returns a zip of the Claude skill folder `flowark-<name>/` (`SKILL.md`, `references/` with "
                    + "the rules, `examples/`). Unzip it into `~/.claude/skills/` or a repository's `.claude/skills/` "
                    + "for Claude Code, or upload the folder as a skill in claude.ai with the GitHub connector. The "
                    + "`name` comes from the list.\n\nExample: `GET /api/v1/onboarding/prompts/product-discovery/claude`",
            responses = @ApiResponse(responseCode = "200", description = "The zip archive.",
                    content = @Content(mediaType = "application/zip", schema = @Schema(type = "string",
                            format = "binary"))))
    @Errors({404})
    public ResponseEntity<byte[]> claude(@PathVariable String name) {
        log.info("get the Claude skill of onboarding prompt {}", LogText.safe(name));
        OnboardingPromptDto prompt = require(name);
        byte[] zip = skills.computeIfAbsent(name, n -> zip(n));
        log.debug("sent the Claude skill of onboarding prompt {} ({} bytes)", prompt.name(), zip.length);
        return ResponseEntity.ok().contentType(ZIP).header(HttpHeaders.CONTENT_DISPOSITION,
                attachment(prompt.skillFileName())).body(zip);
    }

    private OnboardingPromptDto require(String name) {
        return prompts.stream().filter(p -> p.name().equals(name)).findFirst()
                .orElseThrow(() -> ResourceNotFoundException.of("Onboarding prompt", name));
    }

    private static String attachment(String fileName) {
        return ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString();
    }

    private static byte[] read(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + path, e);
        }
    }

    /** The skill folder as a zip, built from the classpath files: {@code flowark-<name>/...}. */
    private static byte[] zip(String name) {
        String base = ROOT + "claude/flowark-" + name + "/";
        try {
            Resource[] found = new PathMatchingResourcePatternResolver().getResources("classpath*:" + base + "**");
            List<String> paths = new ArrayList<>();
            Map<String, Resource> byPath = new ConcurrentHashMap<>();
            for (Resource resource : found) {
                if (!resource.isReadable() || resource.getFilename() == null || resource.contentLength() == 0
                        && resource.getURL().getPath().endsWith("/")) {
                    continue;
                }
                String url = resource.getURL().toString();
                int at = url.lastIndexOf(base);
                if (at < 0 || url.endsWith("/")) {
                    continue;
                }
                String relative = url.substring(at + base.length());
                paths.add(relative);
                byPath.put(relative, resource);
            }
            paths.sort(Comparator.naturalOrder());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
                for (String relative : paths) {
                    ZipEntry entry = new ZipEntry("flowark-" + name + "/" + relative);
                    entry.setTime(0);
                    zip.putNextEntry(entry);
                    try (InputStream in = byPath.get(relative).getInputStream()) {
                        in.transferTo(zip);
                    }
                    zip.closeEntry();
                }
            }
            if (paths.isEmpty()) {
                throw new ResourceNotFoundException("The Claude skill of " + name + " is not packaged");
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot build the skill archive of " + name, e);
        }
    }
}

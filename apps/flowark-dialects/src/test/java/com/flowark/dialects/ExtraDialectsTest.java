package com.flowark.dialects;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.flowark.linking.DialectRegistry;
import com.flowark.linking.YamlDialect;
import com.flowark.linking.golden.GoldenRunner;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Checks a folder of extra dialects (the one {@code FLOWARK_DIALECTS_DIR} points at) without rebuilding Flowark:
 * every dialect file must parse, have golden examples next to it, and every example must build the expected link.
 *
 * <pre>./gradlew :apps:flowark-dialects:checkDialects -PdialectsDir=dialects</pre>
 *
 * Skipped in the normal build, where the system property is not set.
 */
@EnabledIfSystemProperty(named = ExtraDialectsTest.PROPERTY, matches = ".+")
class ExtraDialectsTest {

    static final String PROPERTY = "flowark.dialects.dir";
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private static String name(Path path) {
        return String.valueOf(path.getFileName());
    }

    private static List<Path> yamlFiles(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(p -> name(p).endsWith(".yaml")).sorted().toList();
        }
    }

    @Test
    void shouldParseEveryDialectAndPassItsGoldenExamples() throws IOException {
        Path dir = Path.of(System.getProperty(PROPERTY)).toAbsolutePath().normalize();
        assertThat(dir).as("dialect folder").isDirectory();
        List<Path> files = yamlFiles(dir);
        List<Path> dialects = files.stream().filter(p -> !name(p).endsWith(".examples.yaml")).toList();
        assertThat(dialects).as("dialect files (*.yaml) in %s", dir).isNotEmpty();

        List<String> problems = new ArrayList<>();
        for (Path file : dialects) {
            try (InputStream in = Files.newInputStream(file)) {
                YamlDialect.parse(YAML.readTree(in), file.toString());
            } catch (RuntimeException e) {
                problems.add(name(file) + ": " + e.getMessage());
            }
            Path examples = file.resolveSibling(name(file).replace(".yaml", ".examples.yaml"));
            if (!Files.exists(examples)) {
                problems.add(name(file) + ": no golden examples (" + name(examples) + ")");
            }
        }
        DialectRegistry registry = DialectRegistry.load(dir);
        for (Path file : files) {
            if (name(file).endsWith(".examples.yaml")) {
                try (InputStream in = Files.newInputStream(file)) {
                    GoldenRunner.run(registry, in).forEach(f -> problems.add(f.toString()));
                }
            }
        }
        assertThat(problems).as("problems in %s", dir).isEmpty();
    }
}

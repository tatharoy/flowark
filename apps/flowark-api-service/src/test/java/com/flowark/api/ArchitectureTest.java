package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Environments and platforms are read through the catalog ports so they can later move out of the product into an
 * enterprise shared by many products. Only the owning services and the catalog implementations may touch the tables.
 */
class ArchitectureTest {

    private static final Path SOURCES = Path.of("src/main/java/com/flowark/api");
    private static final Set<String> ALLOWED = Set.of(
            "catalog/RelationalEnvironmentCatalog.java", "catalog/RelationalPlatformCatalog.java",
            "service/EnvironmentService.java", "service/PlatformService.java",
            "domain/repository/EnvironmentRepository.java", "domain/repository/PlatformRepository.java");

    private List<String> offenders(String repository) throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES)) {
            return files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !ALLOWED.contains(SOURCES.relativize(p).toString().replace('\\', '/')))
                    .filter(p -> read(p).contains(repository))
                    .map(p -> SOURCES.relativize(p).toString().replace('\\', '/'))
                    .toList();
        }
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldReadEnvironmentsOnlyThroughTheCatalog() throws IOException {
        assertThat(offenders("EnvironmentRepository")).isEmpty();
    }

    @Test
    void shouldReadPlatformsOnlyThroughTheCatalog() throws IOException {
        assertThat(offenders("PlatformRepository")).isEmpty();
    }

    /** Every endpoint logs what it was asked and what it did, so each controller needs a logger. */
    @Test
    void shouldGiveEveryControllerALogger() throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES.resolve("web/controller"))) {
            List<String> withoutLogger = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> read(p).contains("@RestController"))
                    .filter(p -> !read(p).contains("@Slf4j"))
                    .map(p -> p.getFileName().toString())
                    .toList();
            assertThat(withoutLogger).isEmpty();
        }
    }
}

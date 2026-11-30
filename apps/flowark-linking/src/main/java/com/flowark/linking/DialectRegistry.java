package com.flowark.linking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Finds the dialect of a vendor. Files come from the classpath ({@code flowark/dialects/index.yaml}, shipped by
 * {@code flowark-dialects}) and from an optional folder (extra dialects without a rebuild). An unknown vendor gets the
 * {@code generic} dialect.
 *
 * <p>A vendor can ship several dialect files, one per way its tool is hosted (Dynatrace SaaS, Dynatrace Managed). The
 * tool's address picks the file whose hosting matches; with no match, the file holding the default hosting is used
 * (else the newest). A pin such as {@code dynatrace@2} always wins, so a version number never reaches the user.
 */
public final class DialectRegistry {

    public static final String GENERIC = "generic";
    private static final String BASE = "flowark/dialects/";
    private static final System.Logger LOG = System.getLogger(DialectRegistry.class.getName());
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private final Map<String, NavigableMap<Integer, Dialect>> byVendor = new HashMap<>();
    private final Map<String, String> aliases = new HashMap<>();

    private DialectRegistry() {
    }

    /** Builds a registry from dialects already in memory (tests). */
    public static DialectRegistry of(Collection<? extends Dialect> dialects) {
        DialectRegistry registry = new DialectRegistry();
        dialects.forEach(registry::add);
        registry.requireGeneric();
        return registry;
    }

    /** Loads the shipped dialects, plus every YAML file in {@code extraDir} when it is given. */
    public static DialectRegistry load(Path extraDir) {
        DialectRegistry registry = new DialectRegistry();
        registry.loadClasspath();
        if (extraDir != null) {
            registry.loadDirectory(extraDir);
        }
        registry.requireGeneric();
        return registry;
    }

    /** Loads only the YAML files of a folder (no shipped dialects); the folder must provide the generic dialect. */
    public static DialectRegistry loadFolderOnly(Path dir) {
        DialectRegistry registry = new DialectRegistry();
        registry.loadDirectory(dir);
        registry.requireGeneric();
        return registry;
    }

    public static DialectRegistry load() {
        return load(null);
    }

    private void loadClasspath() {
        try {
            Enumeration<URL> indexes = DialectRegistry.class.getClassLoader().getResources(BASE + "index.yaml");
            while (indexes.hasMoreElements()) {
                JsonNode index = read(indexes.nextElement().openStream(), BASE + "index.yaml");
                for (JsonNode file : index.path("dialects")) {
                    String path = BASE + file.asText();
                    try (InputStream in = DialectRegistry.class.getClassLoader().getResourceAsStream(path)) {
                        if (in == null) {
                            throw new DialectException(path + ": listed in the index but not found");
                        }
                        add(YamlDialect.parse(read(in, path), path));
                    }
                }
            }
        } catch (IOException e) {
            throw new DialectException("Cannot read the shipped dialects: " + e.getMessage(), e);
        }
    }

    private void loadDirectory(Path dir) {
        if (!Files.isDirectory(dir)) {
            LOG.log(System.Logger.Level.WARNING, "Dialect folder {0} does not exist; skipped", dir);
            return;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(p -> p.toString().endsWith(".yaml") && !p.toString().endsWith(".examples.yaml")).sorted()
                    .forEach(files::add);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read dialect folder {0}: {1}", dir, e.getMessage());
            return;
        }
        for (Path file : files) {
            try (InputStream in = Files.newInputStream(file)) {
                add(YamlDialect.parse(read(in, file.toString()), file.toString()));
            } catch (IOException | DialectException e) {
                LOG.log(System.Logger.Level.WARNING, "Dialect file skipped: {0}", e.getMessage());
            }
        }
    }

    private static JsonNode read(InputStream in, String origin) throws IOException {
        try (in) {
            return YAML.readTree(in);
        } catch (IOException e) {
            throw new IOException(origin + ": " + e.getMessage(), e);
        }
    }

    private void add(Dialect dialect) {
        byVendor.computeIfAbsent(dialect.vendor(), k -> new TreeMap<>()).put(dialect.major(), dialect);
        dialect.aliases().forEach(a -> aliases.put(a.toLowerCase(Locale.ROOT), dialect.vendor()));
    }

    private void requireGeneric() {
        if (!byVendor.containsKey(GENERIC)) {
            throw new DialectException("The generic dialect is missing (flowark/dialects/generic/v1.yaml)");
        }
    }

    /** The dialect a tool resolves to, and the hosting its address was recognised as (null when none applies). */
    public record Resolved(Dialect dialect, Hosting hosting) {
    }

    /** The dialect for a vendor key or a pin such as {@code splunk@1}; the generic dialect when unknown. */
    public Dialect find(String vendorOrPin) {
        return lookup(vendorOrPin).orElseGet(this::generic);
    }

    /**
     * The dialect and hosting for a tool at an address: a pin wins; otherwise the first file (newest first) with a
     * hosting whose pattern matches the address; otherwise the vendor's default. Unknown vendors get the generic dialect.
     */
    public Resolved resolve(String vendorOrPin, String address) {
        Optional<NavigableMap<Integer, Dialect>> versions = versions(vendorOrPin);
        if (versions.isEmpty()) {
            return new Resolved(generic(), null);
        }
        if (pinned(vendorOrPin)) {
            Dialect pinned = lookup(vendorOrPin).orElseGet(this::generic);
            return new Resolved(pinned, pinned.hostingFor(address).orElse(null));
        }
        for (Dialect d : versions.get().descendingMap().values()) {
            for (Hosting h : d.hostings()) {
                if (h.matches(address)) {
                    return new Resolved(d, h);
                }
            }
        }
        Dialect preferred = preferred(versions.get());
        return new Resolved(preferred, preferred.hostingFor(address).orElse(null));
    }

    /** Every hosting a vendor offers, with the dialect file that builds its links (newest file first). */
    public List<Resolved> hostings(String vendor) {
        return versions(vendor).map(v -> v.descendingMap().values().stream()
                .flatMap(d -> d.hostings().stream().map(h -> new Resolved(d, h))).toList()).orElse(List.of());
    }

    private static boolean pinned(String vendorOrPin) {
        return vendorOrPin != null && vendorOrPin.indexOf('@') > 0;
    }

    private Optional<NavigableMap<Integer, Dialect>> versions(String vendorOrPin) {
        if (vendorOrPin == null || vendorOrPin.isBlank()) {
            return Optional.empty();
        }
        String text = vendorOrPin.trim().toLowerCase(Locale.ROOT);
        int at = text.indexOf('@');
        if (at > 0) {
            text = text.substring(0, at);
        }
        return Optional.ofNullable(byVendor.get(aliases.getOrDefault(text, text)));
    }

    /** The file used when nothing else decides: the newest one with a default hosting, else the newest. */
    private static Dialect preferred(NavigableMap<Integer, Dialect> versions) {
        return versions.descendingMap().values().stream().filter(d -> d.hostings().stream().anyMatch(Hosting::byDefault))
                .findFirst().orElseGet(() -> versions.lastEntry().getValue());
    }

    public Optional<Dialect> lookup(String vendorOrPin) {
        if (vendorOrPin == null || vendorOrPin.isBlank()) {
            return Optional.empty();
        }
        String text = vendorOrPin.trim().toLowerCase(Locale.ROOT);
        Integer pinned = null;
        int at = text.indexOf('@');
        if (at > 0) {
            try {
                pinned = Integer.valueOf(text.substring(at + 1));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
            text = text.substring(0, at);
        }
        NavigableMap<Integer, Dialect> versions = byVendor.get(aliases.getOrDefault(text, text));
        if (versions == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(pinned == null ? preferred(versions) : versions.get(pinned));
    }

    public Dialect generic() {
        return byVendor.get(GENERIC).lastEntry().getValue();
    }

    /** The default dialect of every vendor (see {@link #resolve}), generic excluded, by vendor key. */
    public List<Dialect> all() {
        return byVendor.entrySet().stream().filter(e -> !GENERIC.equals(e.getKey()))
                .sorted(Map.Entry.comparingByKey()).map(e -> preferred(e.getValue())).toList();
    }

    /** Every version of every vendor (golden examples run against all of them). */
    public List<Dialect> allVersions() {
        return byVendor.values().stream().flatMap(m -> m.values().stream()).toList();
    }
}

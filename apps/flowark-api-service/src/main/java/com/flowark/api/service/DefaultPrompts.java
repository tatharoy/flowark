package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The prompts that ship with Flowark, read from a file at startup. A product has no rows for them until it changes one. */
@Component
public class DefaultPrompts {

    /** One default prompt. */
    public record Default(String key, String name, String text) {
    }

    private final List<Default> all;

    public DefaultPrompts(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource("prompts/default-prompts.json").getInputStream()) {
            this.all = List.copyOf(mapper.readValue(in, new TypeReference<List<Default>>() { }));
        } catch (IOException e) {
            throw new UncheckedIOException("The default prompts cannot be read", e);
        }
    }

    /** In the order they are shown. */
    public List<Default> all() {
        return all;
    }

    public Optional<Default> find(String key) {
        return all.stream().filter(d -> d.key().equals(key)).findFirst();
    }
}

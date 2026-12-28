package com.flowark.api.service;

import com.flowark.api.domain.model.Prompt;
import com.flowark.api.domain.repository.PromptRepository;
import com.flowark.api.support.QueryBlanks;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.support.TokenScan;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.prompt.PromptDto;
import com.flowark.model.prompt.PromptRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Prompt library of a product: the defaults that ship with Flowark merged with what the product saved or changed.
 * A default gets a row only after its first change; the version clients see is 0 until then, so two first changes at
 * once give one of them a 409.
 */
@Service
@Transactional
public class PromptService {

    static final String TOOL = "dynatrace";
    private static final String STALE = "Somebody else changed this prompt in the meantime; read it again";

    private final ProductService products;
    private final PromptRepository prompts;
    private final DefaultPrompts defaults;

    public PromptService(ProductService products, PromptRepository prompts, DefaultPrompts defaults) {
        this.products = products;
        this.prompts = prompts;
        this.defaults = defaults;
    }

    /** Favorites first; within each group the defaults in their order, then the saved ones by name. */
    @Transactional(readOnly = true)
    public List<PromptDto> list(Long productId) {
        products.require(productId);
        Map<String, Prompt> rows = rows(productId);
        List<PromptDto> all = new ArrayList<>();
        defaults.all().forEach(d -> all.add(defaultDto(d, rows.get(d.key()))));
        rows.values().stream().filter(r -> defaults.find(r.getPromptKey()).isEmpty()).map(this::savedDto)
                .sorted(Comparator.comparing(PromptDto::name, String.CASE_INSENSITIVE_ORDER))
                .forEach(all::add);
        all.sort(Comparator.comparing(PromptDto::favorite).reversed());
        return all;
    }

    /** One prompt as it is now; 404 when the product has none with this key. */
    @Transactional(readOnly = true)
    public PromptDto get(Long productId, String key) {
        products.require(productId);
        Optional<Prompt> row = prompts.findByProductIdAndPromptKey(productId, key);
        return defaults.find(key).map(d -> defaultDto(d, row.orElse(null)))
                .or(() -> row.map(this::savedDto))
                .orElseThrow(() -> ResourceNotFoundException.of("Prompt", key));
    }

    public PromptDto create(Long productId, PromptRequest request) {
        products.require(productId);
        Content content = content(productId, null, request, false);
        Prompt row = new Prompt();
        row.setProductId(productId);
        row.setPromptKey("p-" + UUID.randomUUID().toString().replace("-", ""));
        row.setName(content.name());
        row.setText(content.text());
        row.setQuery(content.query());
        row.setQueryTool(content.query() == null ? null : TOOL);
        row.setFavorite(Boolean.TRUE.equals(request.favorite()));
        return savedDto(save(row));
    }

    public PromptDto update(Long productId, String key, PromptRequest request) {
        PromptDto current = get(productId, key);
        if (request.version() == null) {
            throw invalid("version", "Send the version of the prompt you are changing");
        }
        if (request.version() != current.version()) {
            throw new ConflictException(STALE);
        }
        Content content = content(productId, key, request, current.builtIn());
        Prompt row = prompts.findByProductIdAndPromptKey(productId, key).orElseGet(() -> {
            Prompt created = new Prompt();
            created.setProductId(productId);
            created.setPromptKey(key);
            created.setFavorite(true);
            return created;
        });
        Optional<DefaultPrompts.Default> builtIn = defaults.find(key);
        row.setName(builtIn.map(d -> d.name().equals(content.name())).orElse(false) ? null : content.name());
        row.setText(builtIn.map(d -> d.text().equals(content.text())).orElse(false) ? null : content.text());
        if (row.getQuery() != null && !Objects.equals(row.getQuery(), content.query())) {
            row.setPreviousQuery(row.getQuery());
        }
        row.setQuery(content.query());
        row.setQueryTool(content.query() == null ? null : TOOL);
        if (request.favorite() != null) {
            row.setFavorite(request.favorite());
        }
        Prompt saved = save(row);
        return builtIn.map(d -> defaultDto(d, saved)).orElseGet(() -> savedDto(saved));
    }

    /** Deletes a saved prompt; a default gets its own name and text back and keeps its star. */
    public void delete(Long productId, String key) {
        get(productId, key);
        Optional<Prompt> row = prompts.findByProductIdAndPromptKey(productId, key);
        if (row.isEmpty()) {
            return;
        }
        if (defaults.find(key).isPresent()) {
            Prompt kept = row.get();
            kept.setName(null);
            kept.setText(null);
            save(kept);
        } else {
            prompts.delete(row.get());
        }
    }

    /** The checked and cleaned content of a request. */
    private record Content(String name, String text, String query) {
    }

    private Content content(Long productId, String key, PromptRequest request, boolean builtIn) {
        refuseTokens(request.name(), request.text(), request.query());
        String name = TextSanitizer.clean(request.name());
        String text = TextSanitizer.clean(request.text());
        if (name == null) {
            throw invalid("name", "Give the prompt a name");
        }
        if (text == null) {
            throw invalid("text", "Write the question");
        }
        Set<String> unknown = QueryBlanks.unknownInText(text);
        if (!unknown.isEmpty()) {
            throw invalid("text", "Unknown blank " + braces(unknown) + ". The blanks are {workflow}, {system}, "
                    + "{system2}, {system3}, {id} and {correlationId}");
        }
        Set<String> blanks = QueryBlanks.inText(text);
        if (blanks.contains("id") && blanks.contains("correlationId")) {
            throw invalid("text", "A prompt follows one id: use {id} or {correlationId}, not both");
        }
        if (nameTaken(productId, key, name)) {
            throw invalid("name", "Another prompt is already named '" + name + "'");
        }
        String query = normalize(request.query());
        if (query != null) {
            if (builtIn) {
                throw invalid("query", "A default prompt has no query; add a new prompt for it");
            }
            checkQuery(request.queryTool(), query, blanks);
        }
        return new Content(name, text, query);
    }

    /** Line ends as LF and no surrounding space; a query is not HTML, so nothing else is touched. */
    static String normalize(String query) {
        if (query == null) {
            return null;
        }
        String clean = query.replace("\r\n", "\n").trim();
        return clean.isEmpty() ? null : clean;
    }

    private static void checkQuery(String tool, String query, Set<String> textBlanks) {
        if (tool != null && !TOOL.equalsIgnoreCase(tool)) {
            throw invalid("queryTool", "Only Dynatrace queries are supported");
        }
        if (!QueryBlanks.readsOnly(query)) {
            throw invalid("query", "A query must start with fetch or timeseries");
        }
        if (QueryBlanks.inRawString(query)) {
            throw invalid("query", "A blank cannot be inside a \"\"\" string; use ordinary quotes");
        }
        Set<String> blanks = QueryBlanks.inQuery(query);
        if (blanks.contains("workflow")) {
            throw invalid("query", "A query cannot have a {workflow} blank");
        }
        if (!blanks.equals(textBlanks)) {
            throw invalid("text", "The words and the query need the same blanks: the words have " + braces(textBlanks)
                    + ", the query has " + braces(blanks) + " (in quotes)");
        }
    }

    static void refuseTokens(String... values) {
        for (String value : values) {
            if (TokenScan.looksLikeToken(value)) {
                throw new BadRequestException("This looks like it contains a token or key; take it out. Flowark never "
                        + "stores a secret");
            }
        }
    }

    private boolean nameTaken(Long productId, String key, String name) {
        boolean reserved = defaults.all().stream()
                .anyMatch(d -> !d.key().equals(key) && d.name().equalsIgnoreCase(name));
        return reserved || list(productId).stream()
                .anyMatch(p -> !p.key().equals(key) && p.name().equalsIgnoreCase(name));
    }

    private static String braces(Set<String> blanks) {
        return blanks.isEmpty() ? "none" : blanks.stream().sorted().map(b -> "{" + b + "}")
                .collect(Collectors.joining(", "));
    }

    private static BadRequestException invalid(String field, String message) {
        return new BadRequestException(message, List.of(new FieldErrorDetail(field, message)));
    }

    private Prompt save(Prompt row) {
        try {
            return prompts.saveAndFlush(row);
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
            throw new ConflictException(STALE);
        }
    }

    private Map<String, Prompt> rows(Long productId) {
        return prompts.findByProductId(productId).stream()
                .collect(Collectors.toMap(Prompt::getPromptKey, Function.identity()));
    }

    private PromptDto defaultDto(DefaultPrompts.Default d, Prompt row) {
        if (row == null) {
            return new PromptDto(d.key(), d.name(), d.text(), true, true, false, 0, null, null, null);
        }
        return new PromptDto(d.key(), row.getName() == null ? d.name() : row.getName(),
                row.getText() == null ? d.text() : row.getText(), row.isFavorite(), true,
                row.getName() != null || row.getText() != null, row.getVersion() + 1, null, null, null);
    }

    private PromptDto savedDto(Prompt row) {
        return new PromptDto(row.getPromptKey(), row.getName(), row.getText(), row.isFavorite(), false, false,
                row.getVersion(), row.getQuery(), row.getQueryTool(), row.getPreviousQuery());
    }
}

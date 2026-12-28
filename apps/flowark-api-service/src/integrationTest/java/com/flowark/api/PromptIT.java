package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.prompt.PromptRequest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The Prompt library of a product: the defaults that ship with Flowark and the ones people save. */
class PromptIT extends AbstractApiIT {

    private static final String QUERY = "fetch logs | filter service.name == \"{system}\" | summarize count(), by:{system}";

    @Autowired
    private JdbcTemplate jdbc;

    private long productId;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Prompts");
        base = "/api/v1/products/" + productId + "/prompts";
    }

    private JsonNode list() throws Exception {
        return json(mvc.perform(get(base)).andExpect(status().isOk()));
    }

    private JsonNode byKey(String key) throws Exception {
        for (JsonNode p : list()) {
            if (key.equals(p.get("key").asText())) {
                return p;
            }
        }
        throw new AssertionError("no prompt " + key);
    }

    private List<String> names() throws Exception {
        List<String> out = new ArrayList<>();
        list().forEach(p -> out.add(p.get("name").asText()));
        return out;
    }

    private PromptRequest request(String name, String text, Boolean favorite, Long version) {
        return new PromptRequest(name, text, favorite, version, null, null);
    }

    private JsonNode create(String name, String text, Boolean favorite) throws Exception {
        return json(postJson(base, request(name, text, favorite, null)).andExpect(status().isCreated()));
    }

    private JsonNode refused(PromptRequest request) throws Exception {
        return json(postJson(base, request).andExpect(status().isBadRequest()));
    }

    @Test
    void shouldListTheFiveDefaultsAsFavoritesInOrderWithoutWritingRows() throws Exception {
        JsonNode list = list();
        assertThat(list).extracting(p -> p.get("key").asText()).containsExactly("full-health-check", "what-failed",
                "system-healthy", "follow-id", "follow-correlation-id");
        for (JsonNode p : list) {
            assertThat(p.get("favorite").asBoolean()).isTrue();
            assertThat(p.get("builtIn").asBoolean()).isTrue();
            assertThat(p.get("changed").asBoolean()).isFalse();
            assertThat(p.get("version").asLong()).isZero();
            assertThat(p.has("query")).isFalse();
        }
        assertThat(list.get(4).get("text").asText())
                .isEqualTo("Follow correlation id {correlationId} through every system. Show where it stopped.");
        assertThat(jdbc.queryForObject("select count(*) from prompts", Integer.class)).isZero();
    }

    @Test
    void shouldAnswerNotFoundForAnUnknownProductOrPrompt() throws Exception {
        mvc.perform(get("/api/v1/products/999999/prompts")).andExpect(status().isNotFound());
        putJson(base + "/nope", request("A", "B", true, 0L)).andExpect(status().isNotFound());
        mvc.perform(delete(base + "/nope")).andExpect(status().isNotFound());
    }

    @Test
    void shouldAddAPromptAndListFavoritesFirstThenByName() throws Exception {
        JsonNode zulu = create("Zulu", "Is {system} fine?", false);
        create("alpha", "Anything on fire?", true);
        create("Bravo", "Anything slow?", false);
        assertThat(zulu.get("key").asText()).startsWith("p-");
        assertThat(zulu.get("builtIn").asBoolean()).isFalse();
        assertThat(zulu.get("version").asLong()).isZero();
        assertThat(names()).containsExactly("Full health check", "What failed", "Is this system healthy", "Follow one id",
                "Follow a correlation id", "alpha", "Bravo", "Zulu");
    }

    @Test
    void shouldStripHtmlFromNameAndText() throws Exception {
        JsonNode saved = create("<b>Bold</b>", "Is <script>x</script> fine?", true);
        assertThat(saved.get("name").asText()).isEqualTo("Bold");
        assertThat(saved.get("text").asText()).isEqualTo("Is x fine?");
    }

    @Test
    void shouldRefuseWhatIsNotAPrompt() throws Exception {
        refused(request(" ", "text", null, null));
        refused(request("<i></i>", "text", null, null));
        refused(request("name", "", null, null));
        assertThat(refused(request("n", "Check {worflow}", null, null)).get("message").asText()).contains("{worflow}");
        refused(request("n", "{id} and {correlationId}", null, null));
        assertThat(refused(request("n", "token dt0s16.ABCDEFGH.0123456789", null, null)).toString())
                .doesNotContain("dt0s16.ABCDEFGH");
        refused(request("ghp_abcdefghijklmnop", "text", null, null));
    }

    @Test
    void shouldRefuseANameThatIsAlreadyUsedWhateverTheCapitals() throws Exception {
        create("Mine", "one", true);
        refused(request("MINE", "two", null, null));
        refused(request("what FAILED", "two", null, null));
        assertThat(names()).hasSize(6);
    }

    @Test
    void shouldChangeAPromptAndRefuseAnOldVersionWith409() throws Exception {
        String key = create("Mine", "one", true).get("key").asText();
        JsonNode changed = json(putJson(base + "/" + key, request("Mine", "two", false, 0L)).andExpect(status().isOk()));
        assertThat(changed.get("text").asText()).isEqualTo("two");
        assertThat(changed.get("favorite").asBoolean()).isFalse();
        assertThat(changed.get("version").asLong()).isEqualTo(1);
        putJson(base + "/" + key, request("Mine", "three", false, 0L)).andExpect(status().isConflict());
        putJson(base + "/" + key, request("Mine", "three", false, null)).andExpect(status().isBadRequest());
        assertThat(byKey(key).get("text").asText()).isEqualTo("two");
    }

    @Test
    void shouldCreateTheRowOfADefaultOnItsFirstChangeAndKeepItsOwnText() throws Exception {
        JsonNode def = byKey("what-failed");
        JsonNode unstarred = json(putJson(base + "/what-failed",
                request(def.get("name").asText(), def.get("text").asText(), false, 0L)).andExpect(status().isOk()));
        assertThat(unstarred.get("changed").asBoolean()).isFalse();
        assertThat(unstarred.get("favorite").asBoolean()).isFalse();
        assertThat(unstarred.get("version").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from prompts where name is null and text is null",
                Integer.class)).isEqualTo(1);
        assertThat(list()).extracting(p -> p.get("key").asText()).endsWith("what-failed");
        putJson(base + "/what-failed", request("x", "y", false, 0L)).andExpect(status().isConflict());

        JsonNode edited = json(putJson(base + "/what-failed", request("What broke", "What broke in {workflow}?", null, 1L))
                .andExpect(status().isOk()));
        assertThat(edited.get("changed").asBoolean()).isTrue();
        assertThat(edited.get("favorite").asBoolean()).isFalse();
    }

    @Test
    void shouldResetADefaultKeepingItsStar() throws Exception {
        putJson(base + "/what-failed", request("What broke", "Broke?", false, 0L)).andExpect(status().isOk());
        mvc.perform(delete(base + "/what-failed")).andExpect(status().isNoContent());
        JsonNode reset = byKey("what-failed");
        assertThat(reset.get("name").asText()).isEqualTo("What failed");
        assertThat(reset.get("changed").asBoolean()).isFalse();
        assertThat(reset.get("favorite").asBoolean()).isFalse();
        assertThat(reset.get("version").asLong()).isEqualTo(2);
        mvc.perform(delete(base + "/follow-id")).andExpect(status().isNoContent());
        assertThat(byKey("follow-id").get("version").asLong()).isZero();
    }

    @Test
    void shouldDeleteASavedPrompt() throws Exception {
        String key = create("Mine", "one", true).get("key").asText();
        mvc.perform(delete(base + "/" + key)).andExpect(status().isNoContent());
        assertThat(names()).doesNotContain("Mine");
    }

    @Test
    void shouldKeepTheQueryAndTheOneBeforeItsLastChange() throws Exception {
        JsonNode saved = json(postJson(base, new PromptRequest("Errors", "Errors of {system}?", true, null,
                "  " + QUERY + "\r\n", "dynatrace")).andExpect(status().isCreated()));
        assertThat(saved.get("query").asText()).isEqualTo(QUERY);
        assertThat(saved.get("queryTool").asText()).isEqualTo("dynatrace");
        assertThat(saved.has("previousQuery")).isFalse();
        String key = saved.get("key").asText();
        String second = QUERY + " | limit 5";
        JsonNode changed = json(putJson(base + "/" + key, new PromptRequest("Errors", "Errors of {system}?", true, 0L,
                second, null)).andExpect(status().isOk()));
        assertThat(changed.get("previousQuery").asText()).isEqualTo(QUERY);
        JsonNode same = json(putJson(base + "/" + key, new PromptRequest("Errors", "Failures of {system}?", true, 1L,
                second, null)).andExpect(status().isOk()));
        assertThat(same.get("previousQuery").asText()).isEqualTo(QUERY);
    }

    @Test
    void shouldKeepAngleBracketsInAQuery() throws Exception {
        String query = "fetch spans | filter duration < 5s and x > 1";
        JsonNode saved = json(postJson(base, new PromptRequest("Slow", "Anything slow?", true, null, query, null))
                .andExpect(status().isCreated()));
        assertThat(saved.get("query").asText()).isEqualTo(query);
    }

    @Test
    void shouldRefuseAQueryThatDoesNotFitItsWords() throws Exception {
        refused(new PromptRequest("a", "Errors?", true, null, QUERY, null));
        refused(new PromptRequest("b", "Errors of {system} for {id}?", true, null, QUERY, null));
        refused(new PromptRequest("c", "Errors of {system}?", true, null, "data record(a=\"{system}\")", null));
        refused(new PromptRequest("d", "Errors of {workflow}?", true, null, "fetch logs | filter a == \"{workflow}\"",
                null));
        refused(new PromptRequest("e", "Errors of {id}?", true, null, "fetch logs | parse content, \"\"\"{id}\"\"\"", null));
        refused(new PromptRequest("f", "Errors of {system}?", true, null, QUERY, "splunk"));
        refused(new PromptRequest("g", "Errors?", true, null, "fetch logs | filter t == \"ghp_abcdefghijklmnop\"", null));
        putJson(base + "/what-failed", new PromptRequest("What failed", "Errors of {system}?", true, 0L, QUERY, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldDeleteThePromptsWithTheProduct() throws Exception {
        create("Mine", "one", true);
        mvc.perform(delete("/api/v1/products/" + productId)).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from prompts", Integer.class)).isZero();
    }
}

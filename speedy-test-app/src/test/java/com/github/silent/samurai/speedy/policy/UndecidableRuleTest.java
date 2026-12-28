package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.enums.SpeedyEndpoint;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.policy.model.SpeedyPolicy;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/// What a rule does if its condition gives no answer, or meets an empty value.
///
/// A misspelled field or a variable nobody set leaves a condition without an answer. The rule must not
/// be dropped for it: an Allow then grants nothing, and a Deny applies.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class UndecidableRuleTest {

    private static final ObjectMapper JSON = CommonUtil.json();

    private final String run = UUID.randomUUID().toString();
    private final String mine = "mine-" + run;
    private final String other = "other-" + run;

    @Autowired
    private MockMvc mvc;

    private String mineId;
    private String otherId;

    /// Two documents that differ in owner and title. The other one has no abstract.
    @BeforeEach
    void createDocuments() throws Exception {
        mineId = create("{\"title\":\"" + mine + "\",\"owner\":\"" + mine + "\",\"abstractText\":\"m\"}");
        otherId = create("{\"title\":\"" + other + "\",\"owner\":\"" + other + "\"}");
    }

    @AfterEach
    void deleteDocuments() throws Exception {
        for (JsonNode row : payload(query(everything(), Map.of("title", Map.of("$matches", "*" + run + "*"))))) {
            assertEquals(200, send(everything(), delete(url(SpeedyEndpoint.DELETE)).content(key(row.path("id").asText())))
                    .getStatus());
        }
    }

    // ── Conditions without an answer ─────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"ownr\":\"x\"}",
            "{\"owner\":\"${principal.unset}\"}",
            "{\"owner\":{\"$ne\":\"${principal.unset}\"}}",
            "{\"owner\":{\"$gte\":\"${principal.unset}\"}}",
            "{\"owner\":{\"$in\":[\"nobody\",\"${principal.id}\"]}}",
            "{\"owner\":{\"$nin\":[\"nobody\",\"${principal.id}\"]}}",
            "{\"abstractText\":{\"$isnull\":false}}",
            "{\"category.name\":\"x\"}"
    })
    void aConditionWithoutAnAnswerGrantsNothingAndDenies(String condition) throws Exception {
        for (boolean anyVariables : List.of(true, false)) {
            PolicyBuilder start = PolicyBuilder.denyByDefault();
            if (anyVariables) {
                start.principalId(mine);
            }
            SpeedyAuthContext allow = start.rule(rule(PolicyEffect.ALLOW, condition)).build();
            assertEquals(0, payload(query(allow, null)).size());
            assertEquals(0, count(allow));
            // A write rule may only test what the caller can read, so let them read everything here.
            assertNoWriteSucceeds(start.allow("read", PermissionType.READ, "Document.*").build());

            PolicyBuilder denied = PolicyBuilder.allowByDefault().rule(rule(PolicyEffect.DENY, condition));
            if (anyVariables) {
                denied.principalId(mine);
            }
            SpeedyAuthContext deny = denied.build();
            for (JsonNode row : payload(query(deny, Map.of("id", Map.of("$in", List.of(mineId, otherId)))))) {
                assertEquals(1, row.size(), row.toString());
            }
            assertNoWriteSucceeds(deny);
        }
    }

    /// The rest of a condition still counts where it settles the answer: this is how a rule covers
    /// callers with and without an identity.
    @Test
    void onlyThePartWithoutAnAnswerIsLeftOut() throws Exception {
        String either = "{\"$or\":[{\"owner\":\"${principal.unset}\"},{\"title\":\"" + mine + "\"}]}";
        SpeedyAuthContext allow = PolicyBuilder.denyByDefault().rule(rule(PolicyEffect.ALLOW, either)).build();
        JsonNode visible = payload(query(allow, null));
        assertEquals(1, visible.size(), visible.toString());
        assertEquals(mine, visible.get(0).path("owner").asText(), visible.toString());

        String both = "{\"owner\":\"${principal.unset}\",\"title\":\"" + mine + "\"}";
        SpeedyAuthContext deny = PolicyBuilder.denyByDefault()
                .allow("read", PermissionType.READ, "Document.*")
                .rule(rule(PolicyEffect.DENY, both)).build();
        for (JsonNode row : payload(query(deny, Map.of("id", Map.of("$in", List.of(mineId, otherId)))))) {
            boolean isMine = mineId.equals(row.path("id").asText());
            assertEquals(isMine, !row.has("title"), row.toString());
        }
    }

    // ── Empty values ─────────────────────────────────────────────────────

    /// A rule and a query with the same condition have to agree on which rows meet it.
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$lte\":\"z\"}", "{\"$gte\":\"a\"}", "{\"$lt\":\"z\"}", "{\"$gt\":\"a\"}",
            "{\"$between\":[\"a\",\"z\"]}", "{\"$matches\":\"*\"}", "\"m\"", "{\"$in\":[\"m\"]}", "{\"$in\":\"m\"}",
            "{\"$nin\":\"m\"}", "{\"$lte\":\"$title\"}", "{\"$gte\":\"$abstractText\"}"
    })
    void anEmptyValueMeetsNoComparison(String comparison) throws Exception {
        String condition = "{\"abstractText\":" + comparison + "}";
        Set<String> found = Set.copyOf(ids(payload(query(everything(), Map.of("$and", List.of(
                Map.of("id", Map.of("$in", List.of(mineId, otherId))), JSON.readValue(condition, Map.class)))))));

        SpeedyAuthContext allow = PolicyBuilder.denyByDefault()
                .allow("read", PermissionType.READ, "Document.*")
                .rule(new SpeedyPolicy("update", PolicyEffect.ALLOW, Set.of(PermissionType.UPDATE), "Document.*",
                        List.of(condition(condition))))
                .build();
        assertEquals(found.contains(mineId), 200 == rename(allow, mineId).getStatus(), "with a value");
        if (!comparison.contains("$nin")) { // met by an empty value in a rule, see the documentation
            assertFalse(found.contains(otherId), "the query itself");
            assertEquals(403, rename(allow, otherId).getStatus(), "without a value");
        }

        SpeedyAuthContext deny = PolicyBuilder.denyByDefault()
                .allow("read", PermissionType.READ, "Document.*")
                .allow("update", PermissionType.UPDATE, "Document.*")
                .rule(new SpeedyPolicy("deny", PolicyEffect.DENY, Set.of(PermissionType.UPDATE), "Document.*",
                        List.of(condition(condition))))
                .build();
        assertEquals(found.contains(mineId), 403 == rename(deny, mineId).getStatus(), "with a value");
        if (!comparison.contains("$nin")) {
            assertEquals(200, rename(deny, otherId).getStatus(), "without a value");
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private static SpeedyPolicy rule(PolicyEffect effect, String condition) throws Exception {
        return new SpeedyPolicy(effect + "-rows", effect, Set.of(PermissionType.values()), "Document.*",
                List.of(condition(condition)));
    }

    @SuppressWarnings("unchecked")
    private static QueryCondition condition(String json) throws Exception {
        return new QueryCondition(JSON.readValue(json, Map.class));
    }

    private static SpeedyAuthContext everything() {
        return PolicyBuilder.allowByDefault().build();
    }

    /// Every kind of write, on both documents. The rows must be as they were afterwards.
    private void assertNoWriteSucceeds(SpeedyAuthContext caller) throws Exception {
        for (String id : List.of(mineId, otherId)) {
            for (MockHttpServletRequestBuilder write : Stream.of(
                    patch(url(SpeedyEndpoint.UPDATE)).content("{\"id\":\"" + id + "\",\"title\":\"changed-" + run + "\"}"),
                    put(url(SpeedyEndpoint.UPDATE)).content("{\"id\":\"" + id + "\",\"title\":\"changed-" + run
                            + "\",\"owner\":\"" + mine + "\"}"),
                    delete(url(SpeedyEndpoint.DELETE)).content(key(id)),
                    post(url(SpeedyEndpoint.CREATE)).content("[{\"title\":\"changed-" + run + "\",\"owner\":\"" + mine
                            + "\",\"abstractText\":\"m\"}]")).toList()) {
                MockHttpServletResponse response = send(caller, write);
                assertTrue(response.getStatus() == 403 || response.getStatus() == 404 || response.getStatus() == 400,
                        response.getStatus() + " " + response.getContentAsString());
            }
        }
        List<String> titles = payload(query(everything(), Map.of("title", Map.of("$matches", "*" + run + "*"))))
                .findValuesAsText("title");
        assertEquals(Set.of(mine, other), Set.copyOf(titles));
        assertEquals(2, titles.size(), titles.toString());
    }

    private MockHttpServletResponse rename(SpeedyAuthContext caller, String id) throws Exception {
        String title = mineId.equals(id) ? mine : other;
        return send(caller, patch(url(SpeedyEndpoint.UPDATE)).content("{\"id\":\"" + id + "\",\"title\":\"" + title + "\"}"));
    }

    private String create(String document) throws Exception {
        return payload(send(everything(), post(url(SpeedyEndpoint.CREATE)).content("[" + document + "]")))
                .get(0).path("id").asText();
    }

    private int count(SpeedyAuthContext caller) throws Exception {
        MockHttpServletResponse response = send(caller, post(url(SpeedyEndpoint.QUERY)).content("{\"$select\":[\"$count\"]}"));
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return JSON.readTree(response.getContentAsString()).path("count").asInt();
    }

    private MockHttpServletResponse query(SpeedyAuthContext caller, Map<String, Object> where) throws Exception {
        Map<String, Object> page = Map.of("$size", 100);
        return send(caller, post(url(SpeedyEndpoint.QUERY)).content(JSON.writeValueAsString(
                where == null ? Map.of("$page", page) : Map.of("$where", where, "$page", page))));
    }

    private MockHttpServletResponse send(SpeedyAuthContext caller, MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request
                        .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private static String url(SpeedyEndpoint endpoint) {
        return SpeedyConstants.URI + "/Document/" + endpoint.suffix();
    }

    private static String key(String id) {
        return "[{\"id\":\"" + id + "\"}]";
    }

    private static List<String> ids(JsonNode rows) {
        return rows.findValuesAsText("id");
    }

    private static JsonNode payload(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return JSON.readTree(response.getContentAsString()).path("payload");
    }
}

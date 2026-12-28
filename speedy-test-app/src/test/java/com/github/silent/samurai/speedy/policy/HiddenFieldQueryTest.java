package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.enums.SpeedyEndpoint;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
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
import java.util.Set;
import java.util.UUID;

import static com.github.silent.samurai.speedy.policy.PolicyBuilder.denyByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyConditions.fieldEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// A value the response hides must not be readable through the question either. If a caller may
/// filter or sort by a hidden field, a right guess returns the row and a wrong one does not, so the
/// value can be found by trying.
///
/// Two ways a field gets hidden while a query could still use it: a conditional Deny on whole rows,
/// which hides every field but the key of the rows it matches, and a path such as
/// {@code category.id}, which reads the association on the queried row.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class HiddenFieldQueryTest {

    private final String run = UUID.randomUUID().toString();
    private final String hiddenOwner = "hidden-owner-" + run;
    private final String hiddenTitle = "hidden-title-" + run;
    private final String openTitle = "open-title-" + run;

    @Autowired
    private MockMvc mvc;

    private String hiddenId;
    private String openId;

    @BeforeEach
    void createDocuments() throws Exception {
        hiddenId = createDocument(hiddenTitle, hiddenOwner);
        openId = createDocument(openTitle, "open-owner-" + run);
    }

    @AfterEach
    void deleteDocuments() throws Exception {
        SpeedyAuthContext mayDelete = denyByDefault()
                .allow("delete", PermissionType.DELETE, "Document.*")
                .build();
        for (String id : List.of(hiddenId, openId)) {
            MockHttpServletResponse response = send(mayDelete, delete(url("Document", SpeedyEndpoint.DELETE))
                    .content("[{\"id\":\"" + id + "\"}]"));
            assertEquals(200, response.getStatus(), response.getContentAsString());
        }
    }

    // ── A conditional Deny on whole rows ─────────────────────────────────

    /// Each of these would answer whether some row has the guessed title.
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$where\":{\"title\":\"HIDDEN\"}}",
            "{\"$where\":{\"title\":{\"$matches\":\"HIDDEN*\"}}}",
            "{\"$where\":{\"title\":\"HIDDEN\"},\"$select\":[\"$count\"]}",
            "{\"$where\":{\"$or\":[{\"id\":\"none\"},{\"title\":\"HIDDEN\"}]}}",
            "{\"$where\":{\"id\":{\"$ne\":\"$title\"}}}",
            "{\"$orderBy\":{\"title\":\"asc\"}}"
    })
    void aFieldHiddenOnSomeRowsIsRefusedInAQuery(String body) throws Exception {
        assertRefused("title", query(hiddenRows(), "Document", body.replace("HIDDEN", hiddenTitle)));
    }

    @Test
    void aFieldHiddenOnSomeRowsIsRefusedInAUrl() throws Exception {
        assertRefused("title", send(hiddenRows(), get(url("Document") + "?title='" + hiddenTitle + "'")));
        assertRefused("title", send(hiddenRows(), get(url("Document") + "?title='" + hiddenTitle + "'&$select=$count")));
        assertRefused("title", send(hiddenRows(), get(url("Document") + "?$orderBy=title")));
    }

    /// The list itself is unchanged: hidden rows show their key and nothing else.
    @Test
    void aListStillShowsOnlyTheKeyOfHiddenRows() throws Exception {
        JsonNode rows = payload(query(hiddenRows(), "Document", "{\"$page\":{\"$size\":100}}"));

        assertOnlyKey(rowWithId(rows, hiddenId));
        assertEquals(openTitle, rowWithId(rows, openId).path("title").asText());
    }

    /// The key is in the response for every row, so looking a row up by it discloses nothing more.
    @Test
    void aRowCanStillBeLookedUpByItsKey() throws Exception {
        JsonNode hidden = payload(send(hiddenRows(), get(url("Document") + "?id='" + hiddenId + "'")));
        assertEquals(1, hidden.size());
        assertOnlyKey(hidden.get(0));

        JsonNode open = payload(query(hiddenRows(), "Document", "{\"$where\":{\"id\":\"" + openId + "\"}}"));
        assertEquals(1, open.size());
        assertEquals(openTitle, open.get(0).path("title").asText());

        JsonNode sorted = payload(query(hiddenRows(), "Document",
                "{\"$where\":{\"id\":{\"$in\":[\"" + hiddenId + "\",\"" + openId + "\"]}},\"$orderBy\":{\"id\":\"desc\"}}"));
        assertEquals(2, sorted.size());
        assertTrue(sorted.get(0).path("id").asText().compareTo(sorted.get(1).path("id").asText()) > 0);
    }

    /// Without a Deny on rows nothing changes: a field the caller may read on every row is usable.
    @Test
    void aCallerWithOnlyAllowRulesIsNotAffected() throws Exception {
        SpeedyAuthContext readsAll = denyByDefault()
                .allow("read-all", PermissionType.READ, "Document.*")
                .build();

        JsonNode found = payload(query(readsAll, "Document", "{\"$where\":{\"title\":\"" + hiddenTitle + "\"}}"));
        assertEquals(1, found.size());
        assertEquals(hiddenId, found.get(0).path("id").asText());

        JsonNode sorted = payload(query(readsAll, "Document",
                "{\"$where\":{\"title\":{\"$matches\":\"*" + run + "\"}},\"$orderBy\":{\"title\":\"desc\"}}"));
        assertEquals(2, sorted.size());
        assertEquals(openTitle, sorted.get(0).path("title").asText());

        MockHttpServletResponse url = send(readsAll, get(url("Document") + "?title='" + openTitle + "'"));
        assertEquals(1, payload(url).size());
    }

    /// Whether a write succeeds tells the caller what the row holds in the field the rule tests, so
    /// that field has to be readable on every row too.
    @Test
    void aWriteRuleMayNotTestAFieldHiddenOnSomeRows() throws Exception {
        MockHttpServletRequestBuilder rename = patch(url("Document", SpeedyEndpoint.UPDATE))
                .content("{\"id\":\"" + openId + "\",\"title\":\"" + openTitle + "\"}");
        PolicyBuilder mayUpdate = denyByDefault()
                .allow("read-all", PermissionType.READ, "Document.*")
                .allow("update-own", PermissionType.UPDATE, "Document.*",
                        fieldEquals("owner", "open-owner-" + run));

        MockHttpServletResponse accepted = send(mayUpdate.build(), rename);
        assertEquals(200, accepted.getStatus(), accepted.getContentAsString());

        MockHttpServletResponse refused = send(mayUpdate.rule(denyHiddenRows()).build(), rename);
        assertEquals(403, refused.getStatus(), refused.getContentAsString());
        assertEquals("Field 'owner' is used in a policy update condition but is not readable",
                json(refused).path("message").asText());
    }

    // ── A path through an association the caller may not read ────────────

    /// Product 1 is in category 1, named cat-1-1. The caller sees neither fact in a response.
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$where\":{\"name\":\"Product 1\",\"category.id\":\"1\"}}",
            "{\"$where\":{\"name\":\"Product 1\",\"category.name\":\"cat-1-1\"}}",
            "{\"$where\":{\"name\":\"Product 1\",\"category.name\":{\"$matches\":\"cat-1*\"}}}",
            "{\"$where\":{\"name\":\"Product 1\",\"category.id\":\"1\"},\"$select\":[\"$count\"]}",
            "{\"$where\":{\"name\":{\"$ne\":\"$category.name\"}}}",
            "{\"$orderBy\":{\"category.id\":\"asc\"}}",
            "{\"$orderBy\":{\"category.name\":\"asc\"}}"
    })
    void aPathThroughAnUnreadableAssociationIsRefused(String body) throws Exception {
        SpeedyAuthContext denied = denyByDefault()
                .allow("read-products", PermissionType.READ, "Product.*")
                .deny("hide-category", PermissionType.READ, "Product.category")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .build();
        SpeedyAuthContext notGranted = denyByDefault()
                .allow("read-product-names", PermissionType.READ, "Product.name")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .build();

        for (SpeedyAuthContext caller : List.of(denied, notGranted)) {
            JsonNode product = payload(query(caller, "Product", "{\"$where\":{\"name\":\"Product 1\"}}")).get(0);
            assertFalse(product.has("category"), product.toString());

            assertRefused("category", query(caller, "Product", body));
        }
    }

    @Test
    void aPathThroughAnUnreadableAssociationIsRefusedInAUrl() throws Exception {
        SpeedyAuthContext caller = denyByDefault()
                .allow("read-product-names", PermissionType.READ, "Product.name")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .build();

        assertRefused("category", send(caller, get(url("Product") + "?category.id='1'")));
        assertRefused("category", send(caller, get(url("Product") + "?$orderBy=category.name")));
    }

    @Test
    void aPathThroughAReadableAssociationStillWorks() throws Exception {
        SpeedyAuthContext caller = denyByDefault()
                .allow("read-product-names", PermissionType.READ, "Product.name")
                .allow("read-product-category", PermissionType.READ, "Product.category")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .build();

        for (String condition : List.of("\"category.id\":\"1\"", "\"category.name\":\"cat-1-1\"")) {
            JsonNode found = payload(query(caller, "Product",
                    "{\"$where\":{\"name\":\"Product 1\"," + condition + "},\"$orderBy\":{\"category.name\":\"asc\"}}"));
            assertEquals(1, found.size());
        }
    }

    /// A product shows the id of its category even if a rule hides the rest of that category, so a
    /// filter on the id discloses nothing more. The name is hidden and stays refused.
    @Test
    void theKeyOfAHiddenAssociatedRowIsShownAndUsable() throws Exception {
        SpeedyAuthContext caller = denyByDefault()
                .allow("read-products", PermissionType.READ, "Product.*")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .rule(new SpeedyPolicy("hide-category", PolicyEffect.DENY, Set.of(PermissionType.READ), "Category.*",
                        List.of(fieldEquals("name", "cat-1-1"))))
                .build();

        JsonNode product = payload(query(caller, "Product", "{\"$where\":{\"name\":\"Product 1\"}}")).get(0);
        assertEquals("1", product.path("category").path("id").asText(), product.toString());
        assertFalse(product.path("category").has("name"), product.toString());

        JsonNode found = payload(query(caller, "Product", "{\"$where\":{\"name\":\"Product 1\",\"category.id\":\"1\"}}"));
        assertEquals(1, found.size());
        assertRefused("name", query(caller, "Product", "{\"$where\":{\"category.name\":\"cat-1-1\"}}"));
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    /// Reads every document except those of the hidden owner.
    private SpeedyAuthContext hiddenRows() {
        return denyByDefault()
                .allow("read-all", PermissionType.READ, "Document.*")
                .rule(denyHiddenRows())
                .build();
    }

    private SpeedyPolicy denyHiddenRows() {
        return new SpeedyPolicy("hide-rows", PolicyEffect.DENY, Set.of(PermissionType.READ), "Document.*",
                List.of(fieldEquals("owner", hiddenOwner)));
    }

    private String createDocument(String title, String owner) throws Exception {
        SpeedyAuthContext mayCreate = denyByDefault()
                .allow("create", PermissionType.CREATE, "Document.*")
                .build();
        return payload(send(mayCreate, post(url("Document", SpeedyEndpoint.CREATE))
                .content("[{\"title\":\"" + title + "\",\"owner\":\"" + owner + "\"}]"))).get(0).path("id").asText();
    }

    private MockHttpServletResponse query(SpeedyAuthContext caller, String entity, String body) throws Exception {
        return send(caller, post(url(entity, SpeedyEndpoint.QUERY)).content(body));
    }

    private MockHttpServletResponse send(SpeedyAuthContext caller, MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request
                        .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private static String url(String entity) {
        return SpeedyConstants.URI + "/" + entity;
    }

    private static String url(String entity, SpeedyEndpoint endpoint) {
        return url(entity) + "/" + endpoint.suffix();
    }

    private static JsonNode json(MockHttpServletResponse response) throws Exception {
        return CommonUtil.json().readTree(response.getContentAsString());
    }

    private static JsonNode payload(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return json(response).path("payload");
    }

    private static void assertRefused(String field, MockHttpServletResponse response) throws Exception {
        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertEquals("Field '" + field + "' cannot be used in a filter or sort", json(response).path("message").asText());
    }

    private static void assertOnlyKey(JsonNode row) {
        assertEquals(1, row.size(), row.toString());
        assertTrue(row.has("id"), row.toString());
    }

    private static JsonNode rowWithId(JsonNode rows, String id) {
        for (JsonNode row : rows) {
            if (id.equals(row.path("id").asText())) {
                return row;
            }
        }
        throw new AssertionError("Row " + id + " was not returned: " + rows);
    }
}

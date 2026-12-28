package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.junit.jupiter.params.provider.EnumSource;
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

import static com.github.silent.samurai.speedy.policy.PolicyBuilder.denyByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyConditions.fieldEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/// A rule on a linked field, such as {@code category.name}, is about the linked row. Product and
/// Category both have an {@code id} and a {@code name}, so a rule that looks at the wrong one of the
/// two gives a wrong answer here instead of none.
///
/// The product under test is named like a category it is not in, so that both mistakes show: refusing
/// what the rule allows, and allowing what it does not.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class LinkedFieldRuleTest {

    private static final String CATEGORY_NAME = "category.name";
    private static final String CATEGORY_ID = "category.id";

    private final String run = UUID.randomUUID().toString();
    private final String linkedName = "linked-" + run;
    private final String otherName = "other-" + run;

    @Autowired
    private MockMvc mvc;

    private String linkedId;
    private String otherId;
    private String productId;

    @BeforeEach
    void createRows() throws Exception {
        linkedId = create("Category", "{\"name\":\"" + linkedName + "\"}");
        otherId = create("Category", "{\"name\":\"" + otherName + "\"}");
        // In the linked category, but named like the other one.
        productId = create("Product", product(otherName, linkedId));
    }

    @AfterEach
    void deleteRows() throws Exception {
        JsonNode products = payload(query(everything(), "Product",
                "{\"$where\":{\"name\":{\"$matches\":\"*" + run + "*\"}},\"$page\":{\"$size\":100}}"));
        for (JsonNode product : products) {
            remove("Product", product.path("id").asText());
        }
        JsonNode optional = payload(query(everything(), "FkNullEntity",
                "{\"$where\":{\"name\":{\"$matches\":\"*" + run + "*\"}},\"$page\":{\"$size\":100}}"));
        for (JsonNode row : optional) {
            remove("FkNullEntity", row.path("id").asText());
        }
        remove("Category", linkedId);
        remove("Category", otherId);
    }

    // ── Writes ───────────────────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(value = PermissionType.class, names = {"UPDATE", "REPLACE", "DELETE"})
    void aWriteIsAllowedByTheNameOfTheLinkedRow(PermissionType action) throws Exception {
        assertStatus(403, write(reader().allow("write", action, "Product.*", fieldEquals(CATEGORY_NAME, otherName)), action));
        assertStatus(200, write(reader().allow("write", action, "Product.*", fieldEquals(CATEGORY_NAME, linkedName)), action));
    }

    @ParameterizedTest
    @EnumSource(value = PermissionType.class, names = {"UPDATE", "REPLACE", "DELETE"})
    void aWriteIsAllowedByTheKeyOfTheLinkedRow(PermissionType action) throws Exception {
        assertStatus(403, write(reader().allow("write", action, "Product.*", fieldEquals(CATEGORY_ID, productId)), action));
        assertStatus(403, write(reader().allow("write", action, "Product.*", fieldEquals(CATEGORY_ID, otherId)), action));
        assertStatus(200, write(reader().allow("write", action, "Product.*", fieldEquals(CATEGORY_ID, linkedId)), action));
    }

    /// A rule may name the association itself, which stands for the key of the linked row.
    @ParameterizedTest
    @EnumSource(value = PermissionType.class, names = {"UPDATE", "REPLACE", "DELETE"})
    void aWriteIsDecidedByTheLinkItself(PermissionType action) throws Exception {
        assertStatus(403, write(reader().allow("write", action, "Product.*")
                .rule(deny(action, "Product.*", "category", linkedId)), action));
        assertStatus(403, write(reader().allow("write", action, "Product.*", fieldEquals("category", otherId)), action));
        assertStatus(200, write(reader().allow("write", action, "Product.*", fieldEquals("category", linkedId)), action));
    }

    @ParameterizedTest
    @EnumSource(value = PermissionType.class, names = {"UPDATE", "REPLACE", "DELETE"})
    void aWriteIsDeniedByTheNameOfTheLinkedRow(PermissionType action) throws Exception {
        PolicyBuilder denied = reader().allow("write", action, "Product.*")
                .rule(deny(action, "Product.*", CATEGORY_NAME, linkedName));
        assertStatus(403, write(denied, action));

        PolicyBuilder notDenied = reader().allow("write", action, "Product.*")
                .rule(deny(action, "Product.*", CATEGORY_NAME, otherName));
        assertStatus(200, write(notDenied, action));
    }

    /// The right-hand side of a comparison may be a linked field as well.
    @Test
    void aFieldIsComparedWithTheLinkedRow() throws Exception {
        String sameName = create("Product", product(linkedName, linkedId));
        PolicyBuilder caller = reader().allow("write", PermissionType.UPDATE, "Product.*",
                fieldEquals("name", "$category.name"));

        assertStatus(200, describe(caller, sameName));
        assertStatus(403, describe(caller, productId));
    }

    @Test
    void withoutALinkedRowItsFieldsAreEmpty() throws Exception {
        String none = create("FkNullEntity", "{\"name\":\"none-" + run + "\"}");
        String linked = create("FkNullEntity",
                "{\"name\":\"some-" + run + "\",\"category\":{\"id\":\"" + linkedId + "\"}}");

        PolicyBuilder withoutCategory = optionalWriter(Map.of(CATEGORY_NAME, "$isnull"));
        assertStatus(200, rename(withoutCategory, none));
        assertStatus(403, rename(withoutCategory, linked));

        PolicyBuilder withCategory = optionalWriter(Map.of(CATEGORY_NAME, "$isnotnull"));
        assertStatus(403, rename(withCategory, none));
        assertStatus(200, rename(withCategory, linked));

        // A category that is not there has no name that could come before or after another one.
        for (Object comparison : List.of(
                Map.of("$gte", "a"), Map.of("$lte", "z"), Map.of("$between", List.of("a", "z")),
                Map.of("$matches", "*"))) {
            PolicyBuilder compares = optionalWriter(Map.of(CATEGORY_NAME, comparison));
            assertStatus(403, rename(compares, none));
            assertStatus(200, rename(compares, linked));
        }
    }

    // ── Creating ─────────────────────────────────────────────────────────

    @Test
    void aCreateIsAllowedByTheStoredLinkedRow() throws Exception {
        PolicyBuilder caller = reader().allow("create", PermissionType.CREATE, "Product.*",
                fieldEquals(CATEGORY_NAME, linkedName));

        assertStatus(200, create(caller, product("new-a-" + run, linkedId)));
        assertStatus(403, create(caller, product("new-b-" + run, otherId)));
        assertStatus(403, create(caller, product(linkedName, otherId)));
        assertStatus(403, create(caller, product("new-c-" + run, "no-such-category")));
    }

    /// The link may be sent as a whole object. What it claims about the linked row is not stored and
    /// must not count.
    @Test
    void aCreateIsNotAllowedByWhatTheRequestClaims() throws Exception {
        PolicyBuilder caller = reader().allow("create", PermissionType.CREATE, "Product.*",
                fieldEquals(CATEGORY_NAME, linkedName));

        assertStatus(403, create(caller, "{\"name\":\"new-" + run + "\",\"description\":\"d\",\"category\":"
                + "{\"id\":\"" + otherId + "\",\"name\":\"" + linkedName + "\"}}"));
    }

    @Test
    void aCreateIsDecidedByTheKeyOfTheLinkedRow() throws Exception {
        PolicyBuilder caller = reader().allow("create", PermissionType.CREATE, "Product.*",
                fieldEquals(CATEGORY_ID, linkedId));

        assertStatus(403, create(caller, product("new-a-" + run, otherId)));
        assertStatus(200, create(caller, product("new-b-" + run, linkedId)));
    }

    /// PriceHistory has its product as a read-only view of the key column {@code productId}, so that is
    /// what a request sends.
    @Test
    void aCreateIsDecidedByALinkThatIsAViewOfAKeyField() throws Exception {
        PolicyBuilder allowed = reader().allow("create", PermissionType.CREATE, "PriceHistory.*",
                fieldEquals("product.name", "Product 2"));
        assertStatus(403, createPrice(allowed, "1"));
        assertStatus(200, createPrice(allowed, "2"));
        assertStatus(200, send(everything(), delete(url("PriceHistory", SpeedyEndpoint.DELETE)).content("["
                + priceKey("2") + "]")));

        PolicyBuilder denied = reader().allow("create", PermissionType.CREATE, "PriceHistory.*")
                .rule(deny(PermissionType.CREATE, "PriceHistory.*", "product.name", "Product 2"));
        assertStatus(403, createPrice(denied, "2"));
    }

    // ── Reads ────────────────────────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            ",\"$select\":[\"name\"]",
            ",\"$select\":[\"name\",\"description\"]",
            ",\"$expand\":[\"Category\"]"
    })
    void aReadRuleHidesRowsByTheirLinkedRow(String options) throws Exception {
        String body = "{\"$where\":{\"id\":\"" + productId + "\"}" + options + "}";

        for (Map.Entry<String, String> rule : linkedRow().entrySet()) {
            PolicyBuilder hides = reader().rule(deny(PermissionType.READ, "Product.*", rule.getKey(), rule.getValue()));
            JsonNode hidden = payload(query(hides.build(), "Product", body));
            assertEquals(1, hidden.size());
            assertHidden(hidden.get(0));
        }

        PolicyBuilder hidesOthers = reader().rule(deny(PermissionType.READ, "Product.*", CATEGORY_NAME, otherName));
        JsonNode shown = payload(query(hidesOthers.build(), "Product", body));
        assertEquals(otherName, shown.get(0).path("name").asText(), shown.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"$select\":[\"name\"]", ",\"$expand\":[\"Category\"]"})
    void aReadRuleShowsRowsByTheirLinkedRow(String options) throws Exception {
        String body = "{\"$where\":{\"id\":\"" + productId + "\"}" + options + "}";

        for (Map.Entry<String, String> rule : linkedRow().entrySet()) {
            JsonNode visible = payload(query(readsWhere(rule.getKey(), rule.getValue()), "Product", body));
            assertEquals(1, visible.size());
            assertEquals(otherName, visible.get(0).path("name").asText(), visible.toString());
        }
        assertEquals(0, payload(query(readsWhere(CATEGORY_NAME, otherName), "Product", body)).size());
    }

    /// A rule may also be about a row that is only in the response because it was expanded.
    @Test
    void aReadRuleAlsoCoversExpandedRows() throws Exception {
        String supplierId = create("Supplier", "{\"name\":\"s-" + run + "\",\"phoneNo\":\"" + run.substring(0, 12)
                + "\",\"altPhoneNo\":\"" + run.substring(24) + "\"}");
        String procurementId = create("Procurement", "{\"product\":{\"id\":\"" + productId + "\"},\"supplier\":{\"id\":\""
                + supplierId + "\"},\"amount\":1.0,\"dueAmount\":1.0,\"purchaseDate\":\"2026-01-01T00:00:00Z\"}");
        try {
            String body = "{\"$where\":{\"id\":\"" + procurementId + "\"},\"$expand\":[\"Product\"]}";
            PolicyBuilder caller = reader().allow("read-procurements", PermissionType.READ, "Procurement.*");

            JsonNode shown = payload(query(caller.build(), "Procurement", body)).get(0).path("product");
            assertEquals(otherName, shown.path("name").asText(), shown.toString());

            JsonNode hidden = payload(query(
                    caller.rule(deny(PermissionType.READ, "Product.*", CATEGORY_NAME, linkedName)).build(),
                    "Procurement", body)).get(0).path("product");
            assertEquals(productId, hidden.path("id").asText(), hidden.toString());
            assertHidden(hidden);
        } finally {
            remove("Procurement", procurementId);
            remove("Supplier", supplierId);
        }
    }

    /// The row a PATCH returns is a read as well, and shows the state after the write.
    @Test
    void theRowAPatchReturnsIsFilteredByItsNewLinkedRow() throws Exception {
        PolicyBuilder caller = reader().allow("write", PermissionType.UPDATE, "Product.*")
                .rule(deny(PermissionType.READ, "Product.*", CATEGORY_NAME, otherName));

        JsonNode shown = payload(describe(caller, productId)).get(0);
        assertEquals(otherName, shown.path("name").asText(), shown.toString());

        JsonNode hidden = payload(send(caller, patch(url("Product", SpeedyEndpoint.UPDATE))
                .content("{\"id\":\"" + productId + "\",\"category\":{\"id\":\"" + otherId + "\"}}"))).get(0);
        assertHidden(hidden);
    }

    /// The same for a rule on the row's own field: a request that does not select what the rule reads
    /// must not get around it.
    @Test
    void selectingFieldsDoesNotBypassARule() throws Exception {
        String body = "{\"$where\":{\"id\":\"" + productId + "\"},\"$select\":[\"description\"]}";

        PolicyBuilder hides = reader().rule(deny(PermissionType.READ, "Product.*", "name", otherName));
        assertHidden(payload(query(hides.build(), "Product", body)).get(0));

        JsonNode visible = payload(query(readsWhere("name", otherName), "Product", body)).get(0);
        assertTrue(visible.has("description"), visible.toString());
        assertFalse(visible.has("name"), visible.toString());

        MockHttpServletResponse url = send(hides,
                get(url("Product") + "?id='" + productId + "'&$select=description"));
        assertHidden(payload(url).get(0));
    }

    // ── What a write tells about the linked row ──────────────────────────

    /// Whether the write succeeds tells what the linked field holds, so the caller has to be able to
    /// read that field, and to see which row is linked.
    @ParameterizedTest
    @EnumSource(value = PermissionType.class, names = {"UPDATE", "REPLACE", "DELETE"})
    void aWriteRuleMayOnlyTestALinkedFieldTheCallerCanRead(PermissionType action) throws Exception {
        PolicyBuilder noCategoryName = denyByDefault()
                .allow("read-products", PermissionType.READ, "Product.*")
                .allow("write", action, "Product.*", fieldEquals(CATEGORY_NAME, linkedName));
        assertNotReadable("name", write(noCategoryName, action));

        PolicyBuilder hiddenOnSomeRows = reader()
                .rule(deny(PermissionType.READ, "Category.*", "name", otherName))
                .allow("write", action, "Product.*", fieldEquals(CATEGORY_NAME, linkedName));
        assertNotReadable("name", write(hiddenOnSomeRows, action));

        for (String field : List.of(CATEGORY_NAME, CATEGORY_ID)) {
            PolicyBuilder noLink = denyByDefault()
                    .allow("read-name", PermissionType.READ, "Product.name")
                    .allow("read-categories", PermissionType.READ, "Category.*")
                    .allow("write", action, "Product.*", fieldEquals(field, linkedName));
            assertNotReadable("category", write(noLink, action));
        }

        // The other way round: the row's own name is not what the rule tests.
        PolicyBuilder noProductName = denyByDefault()
                .allow("read-link", PermissionType.READ, "Product.category")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .allow("write", action, "Product.*", fieldEquals(CATEGORY_NAME, linkedName));
        assertStatus(200, write(noProductName, action));
    }

    /// The caller chooses the category of a new product, so the key says nothing new. Its name does.
    @Test
    void aCreateRuleMayOnlyTestALinkedFieldTheCallerCanRead() throws Exception {
        PolicyBuilder byName = denyByDefault()
                .allow("create", PermissionType.CREATE, "Product.*", fieldEquals(CATEGORY_NAME, linkedName));
        assertNotReadable("name", create(byName, product("new-a-" + run, linkedId)));
        assertNotReadable("name", create(byName, product("new-a-" + run, otherId)));

        PolicyBuilder byKey = denyByDefault()
                .allow("create", PermissionType.CREATE, "Product.*", fieldEquals(CATEGORY_ID, linkedId));
        assertStatus(200, create(byKey, product("new-b-" + run, linkedId)));
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    /// The three ways a rule can refer to the category the product is in.
    private Map<String, String> linkedRow() {
        return Map.of(CATEGORY_NAME, linkedName, CATEGORY_ID, linkedId, "category", linkedId);
    }

    private static PolicyBuilder reader() {
        return denyByDefault()
                .allow("read-products", PermissionType.READ, "Product.*")
                .allow("read-categories", PermissionType.READ, "Category.*");
    }

    private static PolicyBuilder optionalWriter(Map<String, Object> condition) {
        return denyByDefault()
                .allow("read-rows", PermissionType.READ, "FkNullEntity.*")
                .allow("read-categories", PermissionType.READ, "Category.*")
                .allow("write", PermissionType.UPDATE, "FkNullEntity.*", new QueryCondition(condition));
    }

    private static SpeedyAuthContext readsWhere(String field, String value) {
        return denyByDefault()
                .allow("read-id", PermissionType.READ, "Product.id")
                .allow("read-products", PermissionType.READ, "Product.*", fieldEquals(field, value))
                .allow("read-categories", PermissionType.READ, "Category.*")
                .build();
    }

    private static SpeedyPolicy deny(PermissionType action, String resource, String field, String value) {
        return new SpeedyPolicy("deny-rows", PolicyEffect.DENY, Set.of(action), resource,
                List.of(fieldEquals(field, value)));
    }

    private static SpeedyAuthContext everything() {
        return PolicyBuilder.allowByDefault().build();
    }

    private static String product(String name, String categoryId) {
        return "{\"name\":\"" + name + "\",\"description\":\"d\",\"category\":{\"id\":\"" + categoryId + "\"}}";
    }

    /// Sends the smallest request of this kind for the product under test.
    private MockHttpServletResponse write(PolicyBuilder caller, PermissionType action) throws Exception {
        return switch (action) {
            case UPDATE -> describe(caller, productId);
            case REPLACE -> send(caller, put(url("Product", SpeedyEndpoint.UPDATE))
                    .content("{\"id\":\"" + productId + "\"," + product(otherName, linkedId).substring(1)));
            case DELETE -> send(caller, delete(url("Product", SpeedyEndpoint.DELETE))
                    .content("[{\"id\":\"" + productId + "\"}]"));
            default -> throw new IllegalArgumentException(action.name());
        };
    }

    private MockHttpServletResponse describe(PolicyBuilder caller, String id) throws Exception {
        return send(caller, patch(url("Product", SpeedyEndpoint.UPDATE))
                .content("{\"id\":\"" + id + "\",\"description\":\"changed\"}"));
    }

    private MockHttpServletResponse rename(PolicyBuilder caller, String id) throws Exception {
        return send(caller, patch(url("FkNullEntity", SpeedyEndpoint.UPDATE))
                .content("{\"id\":\"" + id + "\",\"name\":\"renamed-" + run + "\"}"));
    }

    private MockHttpServletResponse createPrice(PolicyBuilder caller, String product) throws Exception {
        return send(caller, post(url("PriceHistory", SpeedyEndpoint.CREATE)).content("["
                + priceKey(product).replace("}", ",\"price\":1.5}") + "]"));
    }

    private static String priceKey(String product) {
        return "{\"productId\":\"" + product + "\",\"effectiveAt\":\"1999-12-31T00:00:00\"}";
    }

    private MockHttpServletResponse create(PolicyBuilder caller, String body) throws Exception {
        return send(caller, post(url("Product", SpeedyEndpoint.CREATE)).content("[" + body + "]"));
    }

    private String create(String entity, String body) throws Exception {
        return payload(send(everything(), post(url(entity, SpeedyEndpoint.CREATE)).content("[" + body + "]")))
                .get(0).path("id").asText();
    }

    private void remove(String entity, String id) throws Exception {
        assertStatus(200, send(everything(), delete(url(entity, SpeedyEndpoint.DELETE))
                .content("[{\"id\":\"" + id + "\"}]")));
    }

    private MockHttpServletResponse query(SpeedyAuthContext caller, String entity, String body) throws Exception {
        return send(caller, post(url(entity, SpeedyEndpoint.QUERY)).content(body));
    }

    private MockHttpServletResponse send(PolicyBuilder caller, MockHttpServletRequestBuilder request) throws Exception {
        return send(caller.build(), request);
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

    private static JsonNode payload(MockHttpServletResponse response) throws Exception {
        assertStatus(200, response);
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload");
    }

    private static void assertStatus(int expected, MockHttpServletResponse response) throws Exception {
        assertEquals(expected, response.getStatus(), response.getContentAsString());
    }

    /// A hidden row may show its key, if the request selects it, and nothing else.
    private static void assertHidden(JsonNode row) {
        row.fieldNames().forEachRemaining(name -> assertEquals("id", name, row.toString()));
    }

    private static void assertNotReadable(String field, MockHttpServletResponse response) throws Exception {
        assertStatus(403, response);
        String message = CommonUtil.json().readTree(response.getContentAsString()).path("message").asText();
        assertTrue(message.startsWith("Field '" + field + "' is used in a policy ")
                && message.endsWith(" condition but is not readable"), message);
    }
}

package com.github.silent.samurai.speedy.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyConditions;
import com.github.silent.samurai.speedy.policy.PolicyTestConfiguration;
import com.github.silent.samurai.speedy.policy.SpeedyAuthContext;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// {@code $in} and {@code $nin} on a field of a linked row, and on the link itself. Products and
/// categories both have an {@code id} and a {@code name}; every product here is named like a category it
/// is not in, so that a filter on the wrong table finds the wrong rows.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class LinkedFieldListFilterTest {

    private final String run = UUID.randomUUID().toString();
    private final String red = "red-" + run;
    private final String green = "green-" + run;
    private final String blue = "blue-" + run;
    private final Map<String, String> categoryIds = new HashMap<>();
    private final List<String> productIds = new ArrayList<>();

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void createRows() throws Exception {
        for (String name : List.of(red, green, blue)) {
            categoryIds.put(name, create("Category", Map.of("name", name)));
        }
        for (List<String> row : List.of(List.of(green, red), List.of(blue, green), List.of(red, blue))) {
            productIds.add(create("Product", Map.of("name", row.get(0), "description", "",
                    "category", Map.of("id", categoryIds.get(row.get(1))))));
        }
    }

    @AfterEach
    void deleteRows() throws Exception {
        for (String id : productIds) {
            remove("Product", id);
        }
        for (String id : categoryIds.values()) {
            remove("Category", id);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"category", "category.id", "category.name"})
    void aListFindsTheRowsThatLinkToOneOfThem(String field) throws Exception {
        assertEquals(Set.of(red, blue), categoriesOf(products(field, "$in", red, blue)));
        assertEquals(Set.of(green), categoriesOf(products(field, "$in", green)));
        assertEquals(Set.of(), categoriesOf(products(field, "$in")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"category", "category.id", "category.name"})
    void aNegatedListFindsTheOtherRows(String field) throws Exception {
        assertEquals(Set.of(green), categoriesOf(products(field, "$nin", red, blue)));
        assertEquals(Set.of(red, green, blue), categoriesOf(products(field, "$nin")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"category", "category.id", "category.name"})
    void groupsAreCountedForAList(String field) throws Exception {
        MockHttpServletResponse response = send(everything(), "Product", "$aggregate", Map.of(
                "$where", where(field, "$in", red, blue),
                "$groupBy", List.of(Map.of("field", "category.name")),
                "$aggregate", Map.of("rows", Map.of("function", "count"))));

        Set<String> groups = new TreeSet<>();
        payload(response).forEach(group -> groups.add(group.at("/group/category/name").asText()));
        assertEquals(Set.of(red, blue), groups, response.getContentAsString());
    }

    /// The rule becomes part of the query, so it needs the same.
    @ParameterizedTest
    @ValueSource(strings = {"category", "category.id", "category.name"})
    void aReadRuleMayHaveAList(String field) throws Exception {
        SpeedyAuthContext caller = PolicyBuilder.denyByDefault()
                .allow("some-products", PermissionType.READ, "Product.*",
                        PolicyConditions.fieldEquals(field, Map.of("$in", values(field, red, blue))))
                .allow("categories", PermissionType.READ, "Category.*")
                .build();

        assertEquals(Set.of(red, blue), categoriesOf(send(caller, "Product", "$query", Map.of(
                "$expand", List.of("Category"), "$page", Map.of("$size", 1000)))));
    }

    /// Such a link has no single value a list could hold.
    @Test
    void aLinkOfSeveralColumnsIsStillRefused() throws Exception {
        MockHttpServletResponse response = send(everything(), "OrderShipment", "$query",
                Map.of("$where", Map.of("order", Map.of("$in", List.of("1")))));

        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertTrue(response.getContentAsString().contains("spanning 2 columns"), response.getContentAsString());
    }

    private MockHttpServletResponse products(String field, String operator, String... categories) throws Exception {
        return send(everything(), "Product", "$query", Map.of(
                "$where", where(field, operator, categories), "$expand", List.of("Category")));
    }

    private Map<String, Object> where(String field, String operator, String... categories) {
        return Map.of("$and", List.of(
                Map.of("name", Map.of("$matches", "*" + run)),
                Map.of(field, Map.of(operator, values(field, categories)))));
    }

    private List<String> values(String field, String... categories) {
        return List.of(categories).stream()
                .map(name -> field.equals("category.name") ? name : categoryIds.get(name)).toList();
    }

    private Set<String> categoriesOf(MockHttpServletResponse response) throws Exception {
        Set<String> names = new TreeSet<>();
        payload(response).forEach(product -> names.add(product.at("/category/name").asText()));
        return names;
    }

    private static JsonNode payload(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload");
    }

    private MockHttpServletResponse send(SpeedyAuthContext caller, String entity, String operation, Object body)
            throws Exception {
        return mvc.perform(post(SpeedyConstants.URI + "/" + entity + "/" + operation)
                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)
                .contentType(MediaType.APPLICATION_JSON)
                .content(CommonUtil.json().writeValueAsString(body))).andReturn().getResponse();
    }

    private static SpeedyAuthContext everything() {
        return PolicyBuilder.allowByDefault().build();
    }

    private String create(String entity, Map<String, Object> row) throws Exception {
        return payload(send(everything(), entity, "$create", List.of(row))).at("/0/id").asText();
    }

    private void remove(String entity, String id) throws Exception {
        assertEquals(200, mvc.perform(delete(SpeedyConstants.URI + "/" + entity + "/$delete")
                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, everything())
                .contentType(MediaType.APPLICATION_JSON)
                .content("[{\"id\": \"" + id + "\"}]")).andReturn().getResponse().getStatus());
    }
}

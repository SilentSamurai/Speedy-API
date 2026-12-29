package com.github.silent.samurai.speedy.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyConditions;
import com.github.silent.samurai.speedy.policy.PolicyTestConfiguration;
import com.github.silent.samurai.speedy.policy.SpeedyAuthContext;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/// The application reads and writes these rows through JPA, so Speedy has to store every enum the way
/// JPA does. Clients see all of them as numbers.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class EnumStorageTest {

    private final String id = UUID.randomUUID().toString();
    private SpeedyAuthContext caller = PolicyBuilder.allowByDefault().build();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @AfterEach
    void removeRows() {
        inJpa(em -> em.createQuery("delete from EnumStorageEntity e where e.id = :id")
                .setParameter("id", id).executeUpdate());
    }

    @Test
    void speedyReadsWhatJpaWrote() throws Exception {
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);

        assertEquals(CommonUtil.json().readTree("""
                {"id": "%s", "keyPriority": 2, "plain": 2, "asText": 2, "asLetter": 2, "asPoints": 2, "visibility": 1}
                """.formatted(id)), onlyRow(allRows()));
    }

    @Test
    void jpaReadsWhatSpeedyWrote() throws Exception {
        send(HttpMethod.POST, "/$create", """
                [{"id": "%s", "keyPriority": 0, "plain": 1, "asText": 1, "asLetter": 1, "asPoints": 1, "visibility": 0}]
                """.formatted(id));

        assertStored(TaskPriority.LOW, TaskDifficulty.MEDIUM, Visibility.PRIVATE);
    }

    @Test
    void rowsAreFoundByAnEnumInTheirKey() throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.EASY, Visibility.PRIVATE);

        send(HttpMethod.PATCH, "/$update", """
                [{"id": "%s", "keyPriority": 2, "plain": 2, "asText": 2, "asLetter": 2, "asPoints": 2, "visibility": 1}]
                """.formatted(id));

        assertStored(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);
        assertStored(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);

        send(HttpMethod.DELETE, "/$delete", """
                [{"id": "%s", "keyPriority": 0}]
                """.formatted(id));

        assertEquals(2, onlyRow(allRows()).path("keyPriority").asInt());
    }

    @Test
    void aReplaceClearsEnumsThatAreLeftOut() throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.HARD, Visibility.PUBLIC);

        send(HttpMethod.PUT, "/$update", """
                [{"id": "%s", "keyPriority": 0}]
                """.formatted(id));

        assertStored(TaskPriority.LOW, null, null);
        assertEquals(1, query("{\"asLetter\": null, \"visibility\": null}").size());
    }

    @ParameterizedTest
    @CsvSource({"keyPriority, 2, 0", "plain, 2, 0", "asText, 2, 0", "asLetter, 2, 0", "asPoints, 2, 0", "visibility, 1, 0"})
    void filtersCompareWithTheStoredValue(String field, int high, int low) throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);

        for (String condition : List.of("%d", "{\"$in\": [%d]}", "{\"$ne\": " + low + "}")) {
            JsonNode found = onlyRow(query("{\"%s\": %s}".formatted(field, condition.formatted(high))));
            assertEquals(high, found.path(field).asInt(), condition);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"keyPriority", "plain"})
    void positionsAreComparedAsNumbers(String field) throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.MEDIUM, TaskDifficulty.MEDIUM, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PRIVATE);

        List<Integer> found = new ArrayList<>();
        send(HttpMethod.POST, "/$query", """
                {"$where": {"id": "%s", "%s": {"$gte": 1}}, "$orderBy": {"%s": "DESC"}}
                """.formatted(id, field, field)).forEach(row -> found.add(row.path(field).asInt()));

        assertEquals(List.of(2, 1), found);
    }

    @ParameterizedTest
    @CsvSource({"keyPriority, 2", "plain, 2", "asText, 2", "asLetter, 2", "asPoints, 2", "visibility, 1"})
    void groupsAreNamedByTheEnum(String field, int expected) throws Exception {
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);

        JsonNode groups = send(HttpMethod.POST, "/$aggregate", """
                {"$where": {"id": "%s"}, "$groupBy": [{"field": "%s"}], "$aggregate": {"rows": {"function": "count"}}}
                """.formatted(id, field));

        assertEquals(expected, onlyRow(groups).path("group").path(field).asInt(), groups.toString());
    }

    @ParameterizedTest
    @CsvSource({"keyPriority, 2", "plain, 2", "asText, 2", "asLetter, 2", "asPoints, 2", "visibility, 1"})
    void aUrlFindsRowsByTheEnum(String field, int high) throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);

        assertEquals(high, onlyRow(send(HttpMethod.GET, "?id=%s&%s=%d".formatted(id, field, high), ""))
                .path(field).asInt());
        assertEquals(0, send(HttpMethod.GET, "?id=%s&%s=9".formatted(id, field), "").size());
    }

    /// A rule can be written with a number or a text. A value that the enum does not have fits no row,
    /// also none in which the field is empty.
    @ParameterizedTest
    @CsvSource({"keyPriority, 2", "plain, 2", "asText, 2", "asLetter, 2", "asPoints, 2", "visibility, 1"})
    void aRowRuleSelectsRowsByTheEnum(String field, int high) throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.MEDIUM, null, null);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PUBLIC);

        for (Object value : List.of(high, String.valueOf(high))) {
            caller = readsWhere(field, value);
            assertEquals(high, onlyRow(ownRows()).path(field).asInt());
        }
        caller = readsWhere(field, 9);
        assertEquals(0, ownRows().size());
    }

    /// The names are EASY, MEDIUM, HARD, and the letters e, m, h. In the alphabet, HARD comes before MEDIUM.
    @ParameterizedTest
    @ValueSource(strings = {"keyPriority", "plain", "asText", "asLetter", "asPoints"})
    void belowAndAboveFollowTheOrderOfTheEnum(String field) throws Exception {
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.MEDIUM, TaskDifficulty.MEDIUM, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PRIVATE);

        Map<Map<String, Object>, List<Integer>> expected = Map.of(
                Map.of("$lt", 1), List.of(0),
                Map.of("$lte", 1), List.of(0, 1),
                Map.of("$gt", 1), List.of(2),
                Map.of("$gte", 1), List.of(1, 2),
                Map.of("$between", List.of(1, 2)), List.of(1, 2));
        for (Map.Entry<Map<String, Object>, List<Integer>> range : expected.entrySet()) {
            caller = PolicyBuilder.allowByDefault().build();
            assertEquals(range.getValue(), valuesOf(field, query(CommonUtil.json().writeValueAsString(
                    Map.of(field, range.getKey())))), "filter " + range.getKey());

            caller = readsWhere(field, range.getKey());
            assertEquals(range.getValue(), valuesOf(field, ownRows()), "rule " + range.getKey());
        }
        caller = readsWhere(field, Map.of("$lt", 3));
        assertEquals(List.of(0, 1, 2), valuesOf(field, ownRows()), "3 is only a limit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"keyPriority", "plain", "asText", "asLetter", "asPoints"})
    void rowsAreSortedInTheOrderOfTheEnum(String field) throws Exception {
        saveWithJpa(TaskPriority.MEDIUM, TaskDifficulty.MEDIUM, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.HIGH, TaskDifficulty.HARD, Visibility.PRIVATE);
        saveWithJpa(TaskPriority.LOW, TaskDifficulty.EASY, Visibility.PRIVATE);

        for (String direction : List.of("ASC", "DESC")) {
            List<Integer> expected = direction.equals("ASC") ? List.of(0, 1, 2) : List.of(2, 1, 0);
            assertEquals(expected, inOrder("/" + field, send(HttpMethod.POST, "/$query", """
                    {"$where": {"id": "%s"}, "$orderBy": {"%s": "%s"}}
                    """.formatted(id, field, direction))), direction);
            assertEquals(expected, inOrder("/group/" + field, groups(field,
                    "\"$orderBy\": {\"%s\": \"%s\"},".formatted(field, direction))), "groups " + direction);
        }
        assertEquals(List.of(0, 1, 2), inOrder("/group/" + field, groups(field, "")), "groups come in this order too");
    }

    private JsonNode groups(String field, String order) throws Exception {
        return send(HttpMethod.POST, "/$aggregate", """
                {"$where": {"id": "%s"}, "$groupBy": [{"field": "%s"}], %s
                 "$aggregate": {"rows": {"function": "count"}}}
                """.formatted(id, field, order));
    }

    private static List<Integer> inOrder(String path, JsonNode rows) {
        List<Integer> values = new ArrayList<>();
        rows.forEach(row -> values.add(row.at(path).asInt()));
        return values;
    }

    /// 4294967296 has the same last 32 bits as 0.
    @ParameterizedTest
    @CsvSource({"json, 1.5", "json, 4294967296", "json, 1e30", "json, -1", "yaml, 1.5", "yaml, 4294967296", "yaml, -1"})
    void aNumberThatIsNoPositionIsRefused(String format, String number) throws Exception {
        for (String field : List.of("plain", "asText", "asLetter")) {
            MockHttpServletResponse created = respond(HttpMethod.POST, "/$create", format,
                    "[{\"id\": \"%s\", \"keyPriority\": 0, \"%s\": %s}]".formatted(id, field, number));
            assertEquals(400, created.getStatus(), field + ": " + created.getContentAsString());

            MockHttpServletResponse found = respond(HttpMethod.POST, "/$query", format,
                    "{\"$where\": {\"%s\": %s}}".formatted(field, number));
            assertEquals(400, found.getStatus(), field + ": " + found.getContentAsString());
        }
        assertEquals(0, allRows().size());
    }

    /// It is the same number, and some clients write it like this.
    @ParameterizedTest
    @ValueSource(strings = {"json", "yaml"})
    void aPositionMayHaveADecimalPoint(String format) throws Exception {
        MockHttpServletResponse created = respond(HttpMethod.POST, "/$create", format,
                "[{\"id\": \"%s\", \"keyPriority\": 0, \"plain\": 2.0}]".formatted(id));

        assertEquals(200, created.getStatus(), created.getContentAsString());
        assertEquals(2, onlyRow(allRows()).path("plain").asInt());
    }

    private static List<Integer> valuesOf(String field, Iterable<JsonNode> rows) {
        List<Integer> values = new ArrayList<>();
        rows.forEach(row -> values.add(row.path(field).asInt()));
        return values.stream().sorted().toList();
    }

    private static SpeedyAuthContext readsWhere(String field, Object value) {
        return PolicyBuilder.denyByDefault()
                .allow("some-rows", PermissionType.READ, "EnumStorageEntity.*", PolicyConditions.fieldEquals(field, value))
                .build();
    }

    /// The caller may not filter, so the rows of other tests have to be left out here.
    private List<JsonNode> ownRows() throws Exception {
        List<JsonNode> own = new ArrayList<>();
        send(HttpMethod.POST, "/$query", "{}").forEach(row -> {
            if (row.path("id").asText().equals(id)) own.add(row);
        });
        return own;
    }

    private void saveWithJpa(TaskPriority key, TaskDifficulty difficulty, Visibility visibility) {
        EnumStorageEntity row = new EnumStorageEntity();
        row.setId(id);
        row.setKeyPriority(key);
        row.setPlain(difficulty);
        row.setAsText(difficulty);
        row.setAsLetter(difficulty);
        row.setAsPoints(difficulty);
        row.setVisibility(visibility);
        inJpa(em -> em.persist(row));
    }

    private void assertStored(TaskPriority key, TaskDifficulty difficulty, Visibility visibility) {
        inJpa(em -> {
            EnumStorageEntity row = em.find(EnumStorageEntity.class, new EnumStorageEntityId(id, key));
            assertEquals(difficulty, row.getPlain());
            assertEquals(difficulty, row.getAsText());
            assertEquals(difficulty, row.getAsLetter());
            assertEquals(difficulty, row.getAsPoints());
            assertEquals(visibility, row.getVisibility());
        });
    }

    private void inJpa(Consumer<EntityManager> work) {
        try (EntityManager em = entityManagerFactory.createEntityManager()) {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        }
    }

    private JsonNode allRows() throws Exception {
        return send(HttpMethod.POST, "/$query", """
                {"$where": {"id": "%s"}}
                """.formatted(id));
    }

    private JsonNode query(String where) throws Exception {
        return send(HttpMethod.POST, "/$query", """
                {"$where": {"$and": [{"id": "%s"}, %s]}}
                """.formatted(id, where));
    }

    private JsonNode send(HttpMethod method, String operation, String body) throws Exception {
        MockHttpServletResponse response = respond(method, operation, "json", body);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload");
    }

    private MockHttpServletResponse respond(HttpMethod method, String operation, String format, String body) throws Exception {
        return mvc.perform(
                        request(method, SpeedyConstants.URI + "/EnumStorageEntity" + operation)
                                .contentType("application/" + format).content(body)
                                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller))
                .andReturn().getResponse();
    }

    private static JsonNode onlyRow(Iterable<JsonNode> payload) {
        Iterator<JsonNode> rows = payload.iterator();
        assertTrue(rows.hasNext(), "no row");
        JsonNode row = rows.next();
        assertFalse(rows.hasNext(), payload.toString());
        return row;
    }
}

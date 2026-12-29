package com.github.silent.samurai.speedy.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// A Java {@code Long} holds more than an {@code int}. {@link #LARGE} is 1 if only its lower half is kept, so
/// each test also has a row with 1 where that matters.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class LongFieldTest {

    private static final long LARGE = 4294967297L;
    private static final String COSTS = "/speedy/v1/JsonPropertyEntity";
    private static final String IDS = "/speedy/v1/AutoGenIdentityEntity";
    private static final String KEYS = "/speedy/v1/TypedCompositeKeyEntity";

    private final String name = "long-" + UUID.randomUUID();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @AfterEach
    void removeRows() {
        inJpa(em -> {
            em.createQuery("delete from JsonPropertyEntity e where e.name = :name").setParameter("name", name).executeUpdate();
            em.createQuery("delete from TypedCompositeKeyEntity e where e.code = :name").setParameter("name", name).executeUpdate();
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {LARGE, -LARGE, Long.MAX_VALUE, Long.MIN_VALUE})
    void readsWhatJpaWrote(long cost) throws Exception {
        writeInJpa(cost);

        assertEquals(cost, rows(get(COSTS).queryParam("custom_name", name)).get(0).path("custom_cost").longValue());
    }

    @ParameterizedTest
    @ValueSource(longs = {LARGE, -LARGE, Long.MAX_VALUE, Long.MIN_VALUE})
    void jpaReadsWhatSpeedyWrote(long cost) throws Exception {
        String id = rows(post(COSTS + "/$create").content("""
                [{"custom_name": "%s", "custom_cost": %d}]""".formatted(name, cost))).get(0).path("id").asText();
        inJpa(em -> assertEquals(cost, em.find(JsonPropertyEntity.class, id).getCost()));

        rows(patch(COSTS + "/$update").content("""
                {"id": "%s", "custom_cost": 5}""".formatted(id)));
        rows(patch(COSTS + "/$update").content("""
                {"id": "%s", "custom_cost": %d}""".formatted(id, cost)));
        inJpa(em -> assertEquals(cost, em.find(JsonPropertyEntity.class, id).getCost()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"4294967297", "{\"$in\": [4294967297, 4294967298]}", "{\"$gt\": 4294967296}", "{\"$ne\": 1}"})
    void filtersByTheWholeNumber(String filter) throws Exception {
        writeInJpa(1);
        writeInJpa(LARGE);

        JsonNode rows = rows(post(COSTS + "/$query").content("""
                {"$where": {"custom_name": "%s", "custom_cost": %s}}""".formatted(name, filter)));

        assertEquals(1, rows.size(), rows.toString());
        assertEquals(LARGE, rows.get(0).path("custom_cost").longValue());
    }

    @Test
    void addsUpAndGroups() throws Exception {
        writeInJpa(LARGE);
        writeInJpa(LARGE);
        writeInJpa(1);

        JsonNode groups = rows(post(COSTS + "/$aggregate").content("""
                {"$where": {"custom_name": "%s"}, "$groupBy": [{"field": "custom_cost"}],
                 "$aggregate": {"total": {"function": "sum", "field": "custom_cost"}, "rows": {"function": "count"}},
                 "$orderBy": {"total": "desc"}}""".formatted(name)));

        assertEquals(CommonUtil.json().readTree("""
                [{"group": {"custom_cost": 4294967297}, "totals": {"total": 8589934594, "rows": 2}},
                 {"group": {"custom_cost": 1}, "totals": {"total": 1, "rows": 1}}]"""), groups);
    }

    /// A key that lost its upper half would point at a different row.
    @Test
    void largeKeysPointAtTheirOwnRow() throws Exception {
        for (long id : new long[]{1, LARGE}) {
            rows(post(KEYS + "/$create").content("""
                    [{"numId": %d, "effectiveDate": "2024-05-06", "code": "%s", "quantity": 1}]""".formatted(id, name)));
        }

        String key = "\"numId\": %d, \"effectiveDate\": \"2024-05-06\", \"code\": \"%s\"".formatted(LARGE, name);
        rows(patch(KEYS + "/$update").content("{%s, \"quantity\": 9}".formatted(key)));
        inJpa(em -> {
            assertEquals(1, em.find(TypedCompositeKeyEntity.class, keyOf(1)).getQuantity());
            assertEquals(9, em.find(TypedCompositeKeyEntity.class, keyOf(LARGE)).getQuantity());
        });
        assertEquals(9, rows(get(KEYS).queryParam("numId", String.valueOf(LARGE)).queryParam("effectiveDate", "2024-05-06")
                .queryParam("code", name)).get(0).path("quantity").intValue());

        rows(delete(KEYS + "/$delete").content("[{%s}]".formatted(key)));
        JsonNode left = rows(get(KEYS).queryParam("code", name));
        assertEquals(1, left.size());
        assertEquals(1, left.get(0).path("numId").longValue());
    }

    /// Before, this deleted the row whose key is the lower half of the one in the request.
    @Test
    void aLargeKeyDoesNotReachTheRowWithTheSameLowerHalf() throws Exception {
        long id = rows(post(IDS + "/$create").content("[{\"name\": \"%s\"}]".formatted(name))).get(0).path("id").longValue();
        long large = id + 4294967296L;

        assertEquals(404, send(patch(IDS + "/$update").content("{\"id\": %d, \"name\": \"x\"}".formatted(large))).getStatus());
        assertEquals(404, send(delete(IDS + "/$delete").content("[{\"id\": %d}]".formatted(large))).getStatus());
        assertEquals(0, rows(post(IDS + "/$query").content("{\"$where\": {\"id\": {\"$in\": [%d]}}}".formatted(large))).size());

        assertEquals(name, rows(get(IDS).queryParam("id", String.valueOf(id))).get(0).path("name").asText());
        rows(delete(IDS + "/$delete").content("[{\"id\": %d}]".formatted(id)));
    }

    private TypedCompositeKeyEntityId keyOf(long id) {
        TypedCompositeKeyEntityId key = new TypedCompositeKeyEntityId();
        key.setNumId(id);
        key.setEffectiveDate(LocalDate.parse("2024-05-06"));
        key.setCode(name);
        return key;
    }

    private void writeInJpa(long cost) {
        inJpa(em -> {
            JsonPropertyEntity row = new JsonPropertyEntity();
            row.setName(name);
            row.setCost(cost);
            em.persist(row);
        });
    }

    private JsonNode rows(MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = send(request);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload");
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private void inJpa(Consumer<EntityManager> work) {
        try (EntityManager em = entityManagerFactory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                work.accept(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback(); // or SQLite keeps the table locked for the next test
                }
            }
        }
    }
}

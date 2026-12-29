package com.github.silent.samurai.speedy.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.client.test.SpeedyTestResult;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;
import java.util.function.Consumer;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.condition;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.eq;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Speedy has to use the columns that JPA chose, so each test has one of them write and the other one read.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class UnnamedColumnTest {

    private final String id = UUID.randomUUID().toString();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private SpeedyTest speedy;
    private String categoryId;

    @BeforeEach
    void createCategory() {
        speedy = SpeedyTest.mockMvc(mvc);
        categoryId = speedy.create("Category").field("name", "category-" + id).execute().expectOk()
                .jsonPath("$.payload[0].id");
    }

    @AfterEach
    void removeRows() {
        inJpa(em -> em.createQuery("delete from UnnamedColumnEntity e where e.id = :id")
                .setParameter("id", id).executeUpdate());
        speedy.delete("Category").key("id", categoryId).execute().expectOk();
    }

    @ParameterizedTest
    @ValueSource(strings = {"homeTown=Kolkata", "nickName=Kit", "mainCategory.name=category-", "otherCategory.name=category-"})
    void speedyFindsWhatJpaWrote(String filter) throws Exception {
        inJpa(em -> {
            UnnamedColumnEntity row = new UnnamedColumnEntity();
            row.setId(id);
            row.setHomeTown("Kolkata");
            row.setNickName("Kit");
            row.setVisitCount(3);
            row.setMainCategory(em.find(Category.class, categoryId));
            row.setOtherCategory(em.find(Category.class, categoryId));
            em.persist(row);
        });

        String[] parts = filter.split("=");
        SpeedyTestResult result = speedy.query("UnnamedColumnEntity")
                .where(condition("id", eq(id)), condition(parts[0], eq(parts[1].endsWith("-") ? parts[1] + id : parts[1])))
                .execute().expectOk();

        JsonNode rows = CommonUtil.json().readTree(result.responseBody()).path("payload");
        assertEquals(CommonUtil.json().readTree("""
                [{"id": "%s", "homeTown": "Kolkata", "nickName": "Kit", "visitCount": 3,
                  "mainCategory": {"id": "%s"}, "otherCategory": {"id": "%s"}}]
                """.formatted(id, categoryId, categoryId)), rows);
    }

    @Test
    void jpaReadsWhatSpeedyWrote() {
        speedy.create("UnnamedColumnEntity").field("id", id).field("homeTown", "Kolkata").field("visitCount", 4)
                .field("mainCategory.id", categoryId).execute().expectOk();
        speedy.update("UnnamedColumnEntity").key("id", id).field("nickName", "Kit").execute().expectOk();

        inJpa(em -> {
            UnnamedColumnEntity row = em.find(UnnamedColumnEntity.class, id);
            assertEquals("Kolkata", row.getHomeTown());
            assertEquals("Kit", row.getNickName());
            assertEquals(4, row.getVisitCount());
            assertEquals(categoryId, row.getMainCategory().getId());
            assertNull(row.getOtherCategory());
        });
    }

    /// Without an annotation, a field may be left out unless Java has no empty value for it.
    @Test
    void onlyWhatJpaRequiresIsRequired() {
        String message = speedy.create("UnnamedColumnEntity").field("id", id).execute().expectBadRequest().responseBody();

        for (String required : new String[]{"homeTown", "visitCount", "mainCategory"}) {
            assertTrue(message.contains(required), message);
        }
        for (String optional : new String[]{"nickName", "otherCategory"}) {
            assertTrue(!message.contains(optional), message);
        }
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

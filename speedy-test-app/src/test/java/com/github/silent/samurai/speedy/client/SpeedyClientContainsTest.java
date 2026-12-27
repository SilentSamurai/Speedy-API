package com.github.silent.samurai.speedy.client;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.test.MockMvcTransport;
import com.github.silent.samurai.speedy.entity.Category;
import com.github.silent.samurai.speedy.repositories.CategoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.condition;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// {@code contains(text)} must return the rows that hold exactly that text, wherever it stands and
/// whatever it means to LIKE. Each name differs from its neighbour only in the character searched for.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class SpeedyClientContainsTest {

    private static final List<String> NAMES = List.of(
            "cntn-start in front", "in the cntn-mid middle", "at the very cntn-end",
            "cntn 50% off", "cntn 50x off", "cntn a_b", "cntn axb", "cntn c\\d", "cntn cxd", "cntn $name");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categoryRepository;

    private Speedy speedy;
    private List<String> createdIds;

    @BeforeEach
    void createRows() {
        speedy = Speedy.builder().baseUrl("http://localhost").transport(new MockMvcTransport(mvc)).build();
        createdIds = NAMES.stream()
                .map(name -> speedy.create("Category").field("name", name).execute().first(Category.class).getId())
                .toList();
    }

    @AfterEach
    void removeRows() {
        categoryRepository.deleteAllById(createdIds);
    }

    @ParameterizedTest
    @CsvSource({
            "cntn-start,cntn-start in front",
            "cntn-mid,in the cntn-mid middle",
            "cntn-end,at the very cntn-end",
            "cntn 50% off,cntn 50% off",
            "cntn a_b,cntn a_b",
            "cntn c\\d,cntn c\\d",
            "$name,cntn $name"
    })
    void findsOnlyTheRowHoldingTheText(String text, String expected) {
        assertEquals(Set.of(expected), namesContaining(text));
    }

    @Test
    void findsEveryRowHoldingTheText() {
        assertEquals(Set.copyOf(NAMES), namesContaining("cntn"));
    }

    @Test
    void findsNothingWhenNoRowHoldsTheText() {
        assertEquals(Set.of(), namesContaining("cntn-absent"));
    }

    private Set<String> namesContaining(String text) {
        return speedy.query("Category").where(condition("name", contains(text))).pageSize(50).execute()
                .list(Category.class).stream().map(Category::getName).collect(Collectors.toSet());
    }
}

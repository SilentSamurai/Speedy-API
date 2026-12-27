package com.github.silent.samurai.speedy.url;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.repositories.CategoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.condition;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.matches;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// What a GET URL and a `$matches` pattern mean end to end, down to the row they find.
///
/// URLs are passed as {@link URI} rather than as a template, so what is tested is exactly what is
/// written: MockMvc encodes a template itself and would hide how an encoded character is handled.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class SpeedyGetSyntaxTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categoryRepository;

    private final List<String> createdIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        categoryRepository.deleteAllById(createdIds);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "two words", "R&D", "a=b", "50% off?", "C++ #1", "O'Neil", "say \"hi\" now",
            "back\\slash", "http://host/speedy/v1/Category"
    })
    void aFilterFindsTheRowWhoseValueItSpellsOut(String name) throws Exception {
        createCategory(name);
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8);

        for (String value : List.of(encoded, "'" + encoded + "'", "%22" + encoded + "%22")) {
            getCategories("name=" + value)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.payload.length()").value(1))
                    .andExpect(jsonPath("$.payload[0].name").value(name));
        }
    }

    @Test
    void questionMarkMatchesExactlyOneCharacter() {
        createCategory("wild-1");
        createCategory("wild-12");

        expectMatch("wild-?", "wild-1");
        expectMatch("wild-??", "wild-12");
    }

    /// LIKE has wildcards and an escape character of its own; none of them mean anything in a
    /// `$matches` pattern.
    @Test
    void charactersSpecialToLikeMatchThemselves() {
        createCategory("esc\\1_%");
        createCategory("esc\\1xx");

        expectMatch("esc\\1_*", "esc\\1_%");
        expectMatch("esc\\*%", "esc\\1_%");
    }

    @Test
    void negativePageNumberIsABadRequest() throws Exception {
        getCategories("$pageNo=-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Page number must be >= 0")));

        mvc.perform(post(SpeedyConstants.URI + "/Category/$query")
                        .content("{\"$from\":\"Category\",\"$page\":{\"$index\":-1,\"$size\":5}}")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Page number must be >= 0")));
    }

    /// HEAD is GET without the body, which the servlet container drops.
    @Test
    void headIsAnsweredLikeGet() throws Exception {
        mvc.perform(head(SpeedyConstants.URI + "/Category")).andExpect(status().isOk());
        mvc.perform(head(SpeedyConstants.URI + "/$metadata")).andExpect(status().isOk());
        mvc.perform(head(SpeedyConstants.URI + "/NoSuchEntity")).andExpect(status().isBadRequest());
    }

    private ResultActions getCategories(String query) throws Exception {
        return mvc.perform(get(URI.create("http://localhost" + SpeedyConstants.URI + "/Category?" + query)));
    }

    private void createCategory(String name) {
        createdIds.add(SpeedyTest.mockMvc(mvc).create("Category").field("name", name).execute()
                .expectOk().jsonPath("$.payload[0].id"));
    }

    private void expectMatch(String pattern, String onlyName) {
        SpeedyTest.mockMvc(mvc).query("Category").where(condition("name", matches(pattern))).execute()
                .expectOk()
                .expectJsonPath("$.payload.length()", equalTo(1))
                .expectJsonPath("$.payload[0].name", equalTo(onlyName));
    }
}

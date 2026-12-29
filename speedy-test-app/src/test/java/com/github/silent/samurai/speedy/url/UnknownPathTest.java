package com.github.silent.samurai.speedy.url;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// An application may protect `/speedy/v1/Category/$create` with a rule of its own. No other URL may then
/// create a category, and so on for each operation.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class UnknownPathTest {

    @Autowired
    private MockMvc mockMvc;

    private final String name = "unknown-path-" + System.nanoTime();
    private String id;

    @BeforeEach
    void createRow() {
        id = SpeedyTest.mockMvc(mockMvc).create("Category").field("name", name).execute()
                .expectOk().jsonPath("$.payload[0].id");
    }

    @AfterEach
    void deleteRow() {
        SpeedyTest.mockMvc(mockMvc).delete("Category").key("id", id).execute().expectOk();
    }

    @ParameterizedTest
    @CsvSource({
            "POST, /Category", "POST, /Category/x/$create", "POST, /Category/$create/", "POST, /Category/$update",
            "PATCH, /Category", "PATCH, /Category/x/$update", "PATCH, /Category/$update/", "PATCH, /Category/$query",
            "PUT, /Category", "PUT, /Category/x/$update", "PUT, /Category/$update/", "PUT, /Category/$create",
            "DELETE, /Category", "DELETE, /Category/x/$delete", "DELETE, /Category/$delete/", "DELETE, /Category/$query",
    })
    void aWriteToAnotherPathChangesNothing(String method, String path) throws Exception {
        String row = "PATCH".equals(method) || "PUT".equals(method)
                ? "{\"id\":\"" + id + "\",\"name\":\"" + name + "-changed\"}"
                : "[{\"id\":\"" + ("DELETE".equals(method) ? id : name) + "\",\"name\":\"" + name + "-new\"}]";

        mockMvc.perform(request(HttpMethod.valueOf(method), URI.create(SpeedyConstants.URI + path))
                        .contentType(MediaType.APPLICATION_JSON).content(row))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", startsWith("Unknown path for a " + method + " request")));

        expectRows("name=" + name, 1);
        expectRows("name=" + name + "-changed", 0);
        expectRows("name=" + name + "-new", 0);
    }

    /// `/Category/1` used to answer with all categories.
    @ParameterizedTest
    @CsvSource({"/Category/1", "/Category/1/2", "/Category/$query", "/Category/$count", "/$metadata/",
            "/Category/$metadata/", "/Category/x/$metadata"})
    void aReadOfAnotherPathIsRefused(String path) throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + path)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.payload").doesNotExist());
    }

    @Test
    void aSlashAfterTheEntityIsAccepted() throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category/?name=" + name)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload", hasSize(1)));
    }

    private void expectRows(String filter, int count) throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category?" + filter)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload", hasSize(count)));
    }
}

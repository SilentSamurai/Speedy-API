package com.github.silent.samurai.speedy.query;

import com.github.silent.samurai.speedy.TestApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// A query whose filter has a misspelled name must not answer with every row.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class MisspelledKeyTest {

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "{\"$wher\": {\"name\": \"nobody\"}};Unknown clause '$wher'",
            "{\"$Where\": {\"name\": \"nobody\"}};Unknown clause '$Where'",
            "{\"wher\": {\"name\": \"nobody\"}};Unknown clause 'wher'",
            "{\"name\": \"nobody\"};Unknown clause 'name'",
            "{\"$where\": {\"name\": \"nobody\"}, \"$sort\": {\"name\": \"asc\"}};Unknown clause '$sort'",
            "{\"$page\": {\"$pageNo\": 1}};Unknown property '$pageNo' in $page",
            "{\"$select\": [1]};$select takes field names only",
            "{\"$select\": 1};$select takes field names only",
            "{\"$select\": {\"name\": true}};$select takes field names only",
            "{\"$select\": [\"name\", {\"id\": true}]};$select takes field names only",
            "{\"$expand\": [1]};$expand takes field names only"})
    void aQueryWithAnUnknownKeyIsRefused(String body, String message) throws Exception {
        assertRefused(query("application/json", body), message);
    }

    @Test
    void theOtherFormatsRefuseItToo() throws Exception {
        assertRefused(query("application/yaml", "$wher:\n  name: nobody\n"), "Unknown clause '$wher'");
        assertRefused(query("application/xml", "<query><from>Category</from><wher><name>nobody</name></wher></query>"),
                "Unknown clause 'wher'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$from\": \"Category\", \"$where\": {}, \"$select\": [\"name\"], \"$expand\": [], \"$orderBy\": {}, \"$page\": {\"$index\": 0, \"$size\": 1}}",
            "{\"from\": \"Category\", \"where\": {}, \"select\": \"name\", \"expand\": [], \"orderBy\": {}, \"page\": {\"index\": 0, \"size\": 1}}",
            "{\"$select\": null, \"$expand\": [null], \"$page\": {\"$index\": null, \"$size\": null}}",
            "{\"$select\": [\"name\", null]}",
            "{}"})
    void everyKnownKeyIsAccepted(String body) throws Exception {
        MockHttpServletResponse response = query("application/json", body);
        assertEquals(200, response.getStatus(), response.getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"$wher", "$page", "$pagesize", "$count", "$transaction"})
    void aUrlWithAnUnknownParameterIsRefused(String name) throws Exception {
        assertRefused(mvc.perform(get(URI.create("/speedy/v1/Category?" + name + "=1"))).andReturn().getResponse(),
                "Unknown parameter '" + name + "'; a GET request knows $select, $expand, ");
    }

    @Test
    void everyKnownParameterIsAccepted() throws Exception {
        MockHttpServletResponse response = mvc.perform(get(URI.create("/speedy/v1/Category?$select=name&$expand=Category"
                + "&$orderBy=name&$orderByAsc=id&$pageNo=0&$pageSize=1&$format=json"))).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
    }

    /// Only a plain read takes its query from the URL, and older clients still send this one with a write.
    @Test
    void otherRequestsStillIgnoreUrlParameters() throws Exception {
        MockHttpServletResponse response = mvc.perform(post(URI.create("/speedy/v1/Category/$query?$transaction=batch"))
                .contentType("application/json").content("{}")).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
    }

    private MockHttpServletResponse query(String contentType, String body) throws Exception {
        return mvc.perform(post("/speedy/v1/Category/$query").contentType(contentType).accept("application/json").content(body))
                .andReturn().getResponse();
    }

    private static void assertRefused(MockHttpServletResponse response, String message) throws Exception {
        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertTrue(response.getContentAsString().contains(message), response.getContentAsString());
    }
}

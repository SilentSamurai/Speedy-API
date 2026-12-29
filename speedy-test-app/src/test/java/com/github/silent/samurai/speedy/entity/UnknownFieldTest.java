package com.github.silent.samurai.speedy.entity;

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
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// A misspelled field in a write must not be answered with 200. The value would be lost, and a PUT would
/// clear the field that was meant.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class UnknownFieldTest {

    @Autowired
    private MockMvc mockMvc;

    private final String name = "unknown-field-" + System.nanoTime();
    private String id;

    @BeforeEach
    void createRow() {
        id = speedy().create("ValueTestEntity").field("localDate", "2026-02-03").field("doubleValue", 1.5)
                .execute().expectOk().jsonPath("$.payload[0].id");
    }

    @AfterEach
    void deleteRow() {
        speedy().delete("ValueTestEntity").key("id", id).execute().expectOk();
    }

    @ParameterizedTest
    @CsvSource({"PATCH, $update", "PUT, $update", "DELETE, $delete"})
    void aMisspelledFieldChangesNothing(String method, String operation) throws Exception {
        String row = "{\"id\":\"" + id + "\",\"localDat\":\"2027-01-01\",\"doubleValue\":2.5}";

        send(method, "/ValueTestEntity/" + operation, "application/json", "DELETE".equals(method) ? "[" + row + "]" : row,
                400, "Unknown field 'localDat' on entity 'ValueTestEntity'");

        speedy().get("ValueTestEntity").key("id", id).execute().expectOk()
                .expectJsonPath("$.payload[0].localDate", equalTo("2026-02-03"))
                .expectJsonPath("$.payload[0].doubleValue", equalTo(1.5));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "application/json | [{\"name\":\"NAME\"},{\"name\":\"NAME-2\",\"nmae\":\"x\"}]",
            "application/yaml | [{name: NAME}, {name: NAME-2, nmae: x}]",
            "application/xml  | <root><entity><name>NAME</name></entity><entity><name>NAME-2</name><nmae>x</nmae></entity></root>"})
    void aCreateIsRefusedAsAWhole(String format, String body) throws Exception {
        send("POST", "/Category/$create", format, body.replace("NAME", name), 400,
                "Unknown field 'nmae' on entity 'Category'");

        speedy().get("Category").key("name", name).execute().expectOk().expectJsonPath("$.payload", hasSize(0));
    }

    @Test
    void aFieldOfALinkedEntityIsCheckedToo() throws Exception {
        send("POST", "/Product/$create", "application/json",
                "[{\"name\":\"" + name + "\",\"category\":{\"idd\":\"1\"}}]", 400,
                "Unknown field 'idd' on entity 'Category'");
    }

    /// The caller cannot tell a hidden field from one that does not exist.
    @Test
    void anIgnoredFieldIsUnknown() throws Exception {
        send("POST", "/EntityWithIgnoredField/$create", "application/json",
                "[{\"visibleField\":\"" + name + "\",\"hiddenField\":\"x\"}]", 400,
                "Unknown field 'hiddenField' on entity 'EntityWithIgnoredField'");
    }

    /// Clients generated from an older API send null for fields that are gone. That counts as not sent.
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "application/json | {\"id\":\"ID\",\"gone\":null,\"doubleValue\":3.5}",
            "application/yaml | {id: ID, gone: null, doubleValue: 3.5}",
            "application/xml  | <root><id>ID</id><gone/><doubleValue>3.5</doubleValue></root>"})
    void nullForAnUnknownFieldCountsAsNotSent(String format, String body) throws Exception {
        send("PATCH", "/ValueTestEntity/$update", format, body.replace("ID", id), 200, "3.5");
    }

    private void send(String method, String path, String format, String body, int status, String answer) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), URI.create(SpeedyConstants.URI + path))
                        .contentType(format).accept("application/json").content(body))
                .andExpect(status().is(status))
                .andExpect(content().string(containsString(answer)));
    }

    private SpeedyTest speedy() {
        return SpeedyTest.mockMvc(mockMvc);
    }
}

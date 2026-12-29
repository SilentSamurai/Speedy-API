package com.github.silent.samurai.speedy.io;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/// A number or boolean field takes a value that says exactly what will be saved. Before, "abc" was saved as
/// 0, 1.5 as 1 and "yes" as false, all with a status of 200.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class SpeedyIoNumberInputTest {

    private static final String ENTITY = "/speedy/v1/TypedCompositeKeyEntity";
    private static final String STORED = "\"quantity\": 1, \"amount\": 2.5, \"active\": true";

    private final String code = "number-" + UUID.randomUUID();
    private final String key = "\"numId\": 1, \"effectiveDate\": \"2024-05-06\", \"code\": \"" + code + "\"";

    @Autowired
    private MockMvc mvc;

    enum Format {
        JSON, YAML, XML;

        /// One object with the key of the row and one more field, whose value is written in JSON.
        String body(String key, String field, String value) {
            return switch (this) {
                case JSON -> "{" + key + ", \"" + field + "\": " + value + "}";
                case YAML -> key.replace("\"", "").replace(", ", "\n").replace("2024-05-06", "\"2024-05-06\"")
                        + "\n" + field + ": " + value + "\n";
                case XML -> {
                    StringBuilder xml = new StringBuilder("<request>");
                    for (String entry : (key + ", " + field + ": " + value).replace("\"", "").split(", ")) {
                        String[] parts = entry.split(": ", 2);
                        xml.append('<').append(parts[0]).append('>').append(parts[1]).append("</").append(parts[0]).append('>');
                    }
                    yield xml.append("</request>").toString();
                }
            };
        }
    }

    @BeforeEach
    void createRow() throws Exception {
        assertEquals(200, send(HttpMethod.POST, "/$create", Format.JSON, "[{" + key + ", " + STORED + "}]").getStatus());
    }

    @AfterEach
    void removeRow() throws Exception {
        send(HttpMethod.DELETE, "/$delete", Format.JSON, "[{" + key + "}]");
    }

    static Stream<Arguments> refused() {
        return inEachFormat(
                "quantity; \"abc\"", "quantity; 1.5", "quantity; \"1.5\"", "quantity; true", "quantity; 1e30",
                "quantity; 2147483648", "quantity; -2147483649", "quantity; 4294967297", "quantity; 0.99999999999999999999",
                "amount; \"abc\"", "amount; true", "amount; 1e999", "amount; \"NaN\"",
                "active; \"yes\"", "active; \"abc\"", "active; 2", "active; 0.5", "active; -1");
    }

    static Stream<Arguments> accepted() {
        return inEachFormat(
                "quantity; \"42\"; 42", "quantity; 42; 42", "quantity; 42.0; 42", "quantity; 4.2e1; 42", "quantity; -7; -7",
                "quantity; 2147483647; 2147483647", "quantity; -2147483648; -2147483648",
                "amount; \"0.5\"; 0.5", "amount; 7; 7.0", "amount; -1.25e2; -125.0",
                "active; \"false\"; false", "active; false; false", "active; 0; false", "active; 1; true",
                "active; \"TRUE\"; true");
    }

    private static Stream<Arguments> inEachFormat(String... cases) {
        List<Arguments> all = new ArrayList<>();
        for (Format format : Format.values()) {
            for (String each : cases) {
                String[] parts = each.split("; ");
                all.add(parts.length == 2 ? arguments(format, parts[0], parts[1]) : arguments(format, parts[0], parts[1], parts[2]));
            }
        }
        return all.stream();
    }

    @ParameterizedTest
    @MethodSource("refused")
    void aValueTheFieldCannotHoldIsRefused(Format format, String field, String value) throws Exception {
        MockHttpServletResponse change = send(HttpMethod.PATCH, "/$update", format, format.body(key, field, value));

        assertEquals(400, change.getStatus(), change.getContentAsString());
        assertTrue(change.getContentAsString().contains(field + " must be "), change.getContentAsString());
        assertEquals(CommonUtil.json().readTree("{" + STORED + "}"), storedNumbers());
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void aValueThatSaysExactlyWhatIsSavedIsAccepted(Format format, String field, String value, String saved) throws Exception {
        MockHttpServletResponse change = send(HttpMethod.PATCH, "/$update", format, format.body(key, field, value));

        assertEquals(200, change.getStatus(), change.getContentAsString());
        assertEquals(CommonUtil.json().readTree(saved), storedNumbers().path(field));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "quantity;'\"abc\"'", "quantity;1.5", "quantity;true", "amount;'\"abc\"'", "active;'\"yes\"'", "active;2",
            "quantity;{\"$in\": [1, \"abc\"]}", "quantity;{\"$gt\": \"abc\"}", "quantity;{\"$in\": [1, {\"$gt\": 5}]}",
            "quantity;{\"$nin\": [[1]]}"})
    void aFilterWithSuchAValueIsRefused(String field, String value) throws Exception {
        MockHttpServletResponse found = send(HttpMethod.POST, "/$query", Format.JSON,
                "{\"$where\": {\"code\": \"" + code + "\", \"" + field + "\": " + value + "}}");

        assertEquals(400, found.getStatus(), found.getContentAsString());
    }

    /// All of these mean something, although no row can have the number. Cut to 32 bits, 4294967297 is 1.
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "4294967297;0", "{\"$ne\": 4294967297};1", "{\"$lt\": 4294967297};1", "{\"$lte\": 4294967296};1",
            "{\"$gt\": -4294967295};1", "{\"$gte\": 4294967297};0", "{\"$in\": [4294967297, 5]};0",
            "{\"$in\": [4294967297, 1, null]};1", "{\"$nin\": [4294967297]};1", "{\"$between\": [0, 4294967296]};1"})
    void aFilterComparesTheWholeNumber(String value, int rows) throws Exception {
        MockHttpServletResponse found = send(HttpMethod.POST, "/$query", Format.JSON,
                "{\"$where\": {\"code\": \"" + code + "\", \"quantity\": " + value + "}}");

        assertEquals(200, found.getStatus(), found.getContentAsString());
        assertEquals(rows, CommonUtil.json().readTree(found.getContentAsString()).path("payload").size());
    }

    @ParameterizedTest
    @CsvSource({"quantity,abc,400,", "quantity,1.5,400,", "amount,abc,400,", "active,yes,400,", "active,2,400,",
            "quantity,1,200,1", "quantity,4294967297,200,0", "amount,2.5,200,1", "active,true,200,1", "active,0,200,0"})
    void theUrlIsReadTheSameWay(String field, String value, int status, Integer rows) throws Exception {
        MockHttpServletResponse found = mvc.perform(get(ENTITY).queryParam("code", code).queryParam(field, value)).andReturn().getResponse();

        assertEquals(status, found.getStatus(), found.getContentAsString());
        if (rows != null) {
            assertEquals(rows, CommonUtil.json().readTree(found.getContentAsString()).path("payload").size());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"$index\": \"abc\"", "\"$index\": 0.5", "\"$size\": \"abc\"", "\"$size\": 1.5",
            "\"$size\": true", "\"$size\": 4294967297", "\"$index\": {}"})
    void aPageNeedsWholeNumbers(String page) throws Exception {
        for (Format format : new Format[]{Format.JSON, Format.YAML}) {
            MockHttpServletResponse found = send(HttpMethod.POST, "/$query", format, "{\"$page\": {" + page + "}}");
            assertEquals(400, found.getStatus(), found.getContentAsString());
        }
    }

    private JsonNode storedNumbers() throws Exception {
        MockHttpServletResponse found = mvc.perform(get(ENTITY).queryParam("code", code)).andReturn().getResponse();
        JsonNode row = CommonUtil.json().readTree(found.getContentAsString()).at("/payload/0");
        return ((ObjectNode) row).retain("quantity", "amount", "active");
    }

    private MockHttpServletResponse send(HttpMethod method, String action, Format format, String body) throws Exception {
        return mvc.perform(request(method, ENTITY + action).contentType("application/" + format.name().toLowerCase())
                .accept("application/json").content(body)).andReturn().getResponse();
    }
}

package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.policy.PolicyBuilder.allowByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyBuilder.denyByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyConditions.variable;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/// A rule can be written with a value of another type than the field has. For a read it becomes part of
/// the query, for a write it is checked on the loaded row, and both have to decide the same.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class RuleValueTypeTest {

    private static final SpeedyAuthContext EVERYTHING = allowByDefault().build();

    private final String code = "rule-" + UUID.randomUUID();
    private String typedKey;
    private String overrideKey;
    private String timesKey;

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void createRows() throws Exception {
        typedKey = "{\"numId\": 7, \"effectiveDate\": \"2025-01-02\", \"code\": \"" + code + "\"}";
        create("TypedCompositeKeyEntity", typedKey.replace("}",
                ", \"quantity\": 5, \"amount\": 1000000.0, \"active\": true, \"description\": \"12\"}"));
        overrideKey = create("TypeOverrideEntity", "{\"bigIntField\": 5, \"floatField\": 2.5}");
        timesKey = create("ValueTestEntity", "{\"localDateTime\": \"2025-01-02T03:04:00\", "
                + "\"localTime\": \"03:04:00\", \"zonedDateTime\": \"2025-01-02T03:04:00Z\"}");
    }

    @AfterEach
    void removeRows() throws Exception {
        for (Map.Entry<String, String> row : Map.of("TypedCompositeKeyEntity", typedKey,
                "TypeOverrideEntity", overrideKey, "ValueTestEntity", timesKey).entrySet()) {
            send(HttpMethod.DELETE, row.getKey() + "/$delete", "[" + row.getValue() + "]", EVERYTHING);
        }
    }

    static Stream<Arguments> rulesTheRowMeets() {
        return Stream.of(
                arguments("numId", "7"),
                arguments("quantity", 5),
                arguments("quantity", "5"),
                arguments("quantity", 5.0),
                arguments("quantity", Map.of("$lt", "10")),
                arguments("quantity", Map.of("$lt", 5.5)),
                arguments("quantity", Map.of("$gt", 4.5)),
                arguments("quantity", Map.of("$gte", 4.5)),
                arguments("quantity", Map.of("$lte", 5.5)),
                arguments("quantity", Map.of("$between", List.of(4.5, "6"))),
                arguments("quantity", Map.of("$in", List.of("nobody", "5"))),
                arguments("quantity", Map.of("$ne", "nobody")),
                arguments("quantity", Map.of("$nin", List.of("nobody", 5.5))),
                // More than the column can hold, so it is not cut to 5.
                arguments("quantity", Map.of("$lt", 4294967301L)),
                arguments("quantity", Map.of("$ne", 4294967301L)),
                arguments("amount", 1000000),
                arguments("amount", "1000000"),
                arguments("amount", Map.of("$gt", 2000)),
                arguments("amount", Map.of("$in", List.of(1000000, 5))),
                arguments("amount", Map.of("$between", List.of(5, 2000000))),
                arguments("active", "true"),
                arguments("description", 12),
                arguments("effectiveDate", "2025-01-02"),
                arguments("effectiveDate", LocalDate.of(2025, 1, 2)),
                arguments("effectiveDate", Map.of("$lt", "2025-06-01")),
                arguments("bigIntField", "5"),
                arguments("floatField", "2.5"),
                arguments("floatField", Map.of("$lt", 10)),
                arguments("localDateTime", "2025-01-02T03:04"),
                arguments("localDateTime", Map.of("$lt", "2025-01-03T00:00")),
                arguments("localTime", "03:04"),
                arguments("zonedDateTime", "2025-01-02T03:04Z"),
                arguments("zonedDateTime", "2025-01-02T04:04+01:00"),
                arguments("zonedDateTime", Map.of("$lte", "2025-01-02T04:04+01:00")));
    }

    static Stream<Arguments> rulesTheRowDoesNotMeet() {
        return Stream.of(
                // As texts, 1000000 would be less than 2000.
                arguments("amount", Map.of("$lt", 2000)),
                arguments("amount", Map.of("$lt", "2000")),
                arguments("quantity", Map.of("$gt", "10")),
                arguments("quantity", Map.of("$gt", 5.5)),
                arguments("quantity", 5.5),
                arguments("quantity", 4294967301L),
                arguments("quantity", "4294967301"),
                arguments("quantity", Map.of("$in", List.of(4294967301L, 6))),
                arguments("numId", 4294967303L),
                // Another identity than 5.
                arguments("quantity", "05"),
                arguments("quantity", "nobody"),
                arguments("quantity", Map.of("$lt", "nobody")),
                arguments("quantity", Map.of("$gt", "nobody")),
                arguments("quantity", Map.of("$in", List.of("nobody", 5.5))),
                arguments("active", "false"),
                arguments("active", "yes"),
                arguments("effectiveDate", Map.of("$gt", LocalDate.of(2025, 6, 1))),
                arguments("bigIntField", "nobody"),
                arguments("floatField", "nobody"));
    }

    @ParameterizedTest
    @MethodSource("rulesTheRowMeets")
    void aRowThatMeetsTheRuleCanBeReadAndChanged(String field, Object value) throws Exception {
        assertDecision(true, field, value);
    }

    @ParameterizedTest
    @MethodSource("rulesTheRowDoesNotMeet")
    void aRowThatDoesNotMeetTheRuleCanNeitherBeReadNorChanged(String field, Object value) throws Exception {
        assertDecision(false, field, value);
    }

    private void assertDecision(boolean allowed, String field, Object value) throws Exception {
        assertDecision(allowed, denyByDefault(), Map.of(field, value));
        if (value instanceof Map<?, ?> comparison) {
            Object operand = comparison.values().iterator().next();
            if (!(operand instanceof List)) {
                assertDecision(allowed, denyByDefault().variable("value", operand),
                        Map.of(field, Map.of(comparison.keySet().iterator().next(), variable("value"))));
            }
        } else {
            assertDecision(allowed, denyByDefault().variable("value", value), Map.of(field, variable("value")));
        }
    }

    private void assertDecision(boolean allowed, PolicyBuilder caller, Map<String, Object> rule) throws Exception {
        String field = rule.keySet().iterator().next();
        String entity = switch (field) {
            case "bigIntField", "floatField" -> "TypeOverrideEntity";
            case "localDateTime", "localTime", "zonedDateTime" -> "ValueTestEntity";
            default -> "TypedCompositeKeyEntity";
        };
        String key = switch (entity) {
            case "TypeOverrideEntity" -> overrideKey;
            case "ValueTestEntity" -> timesKey;
            default -> typedKey;
        };
        String untestedValue = switch (entity) {
            case "TypeOverrideEntity" -> "\"textField\": \"changed\"";
            case "ValueTestEntity" -> "\"booleanValue\": true";
            default -> "\"active\": true";
        };
        SpeedyAuthContext context = caller
                .allow("read-rows", PermissionType.READ, entity + ".*", new QueryCondition(rule))
                .allow("change-rows", PermissionType.UPDATE, entity + ".*", new QueryCondition(rule))
                .allow("read-tested-field", PermissionType.READ, entity + "." + field)
                .build();

        MockHttpServletResponse read = send(HttpMethod.POST, entity + "/$query", "{}", context);
        assertEquals(200, read.getStatus(), rule + ": " + read.getContentAsString());
        assertEquals(allowed, contains(read, key), "read with " + rule);

        MockHttpServletResponse change = send(HttpMethod.PATCH, entity + "/$update",
                "[" + key.replace("}", ", " + untestedValue + "}") + "]", context);
        assertEquals(allowed ? 200 : 403, change.getStatus(), "write with " + rule + ": " + change.getContentAsString());
    }

    private static boolean contains(MockHttpServletResponse response, String key) throws Exception {
        JsonNode wanted = CommonUtil.json().readTree(key);
        String idField = wanted.has("code") ? "code" : "id";
        for (JsonNode row : CommonUtil.json().readTree(response.getContentAsString()).path("payload")) {
            if (row.path(idField).equals(wanted.path(idField))) {
                return true;
            }
        }
        return false;
    }

    private String create(String entity, String row) throws Exception {
        MockHttpServletResponse response = send(HttpMethod.POST, entity + "/$create", "[" + row + "]", EVERYTHING);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        String id = CommonUtil.json().readTree(response.getContentAsString()).at("/payload/0/id").asText();
        return "{\"id\": \"" + id + "\"}";
    }

    private MockHttpServletResponse send(HttpMethod method, String path, String body, SpeedyAuthContext caller)
            throws Exception {
        return mvc.perform(request(method, SpeedyConstants.URI + "/" + path)
                .contentType(MediaType.APPLICATION_JSON).content(body)
                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)).andReturn().getResponse();
    }
}

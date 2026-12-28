package com.github.silent.samurai.speedy.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.builder.QueryBuilder;
import com.github.silent.samurai.speedy.client.format.JsonFormat;
import com.github.silent.samurai.speedy.client.format.SpeedyFormat;
import com.github.silent.samurai.speedy.client.format.XmlFormat;
import com.github.silent.samurai.speedy.client.format.YamlFormat;
import com.github.silent.samurai.speedy.client.test.MockMvcTransport;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.entity.Supplier;
import com.github.silent.samurai.speedy.repositories.SupplierRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Every condition given to {@code where} must narrow the result. The server skips what it does not
/// know, so a condition sent in the wrong place does not fail: it returns rows nobody asked for.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class SpeedyClientWhereTest {

    private static final String RED = "clwh-red";
    private static final String GREEN = "clwh-green";
    private static final String BLUE = "clwh-blue";
    private static final String NORTH = "clwh-north";
    private static final String SOUTH = "clwh-south";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SupplierRepository supplierRepository;

    private List<Supplier> created;

    @BeforeEach
    void createRows() {
        created = new ArrayList<>();
        for (String address : List.of(NORTH, SOUTH)) {
            for (String name : List.of(RED, GREEN, BLUE)) {
                Supplier supplier = new Supplier();
                supplier.setName(name);
                supplier.setAddress(address);
                supplier.setPhoneNo("clwh-" + created.size());
                supplier.setAltPhoneNo("clwh-alt-" + created.size());
                created.add(supplierRepository.save(supplier));
            }
        }
    }

    @AfterEach
    void removeRows() {
        supplierRepository.deleteAll(created);
    }

    static Stream<Arguments> conditionsAndTheirRows() {
        return Stream.of(
                rows("or", Set.of("red north", "red south", "blue north", "blue south"),
                        or(condition("name", eq(RED)), condition("name", eq(BLUE)))),
                rows("or without a match", Set.of(),
                        or(condition("name", eq("clwh-absent-1")), condition("name", eq("clwh-absent-2")))),
                rows("and", Set.of("red north"),
                        and(condition("name", eq(RED)), condition("address", eq(NORTH)))),
                rows("plain, then or", Set.of("red north", "green north"),
                        condition("address", eq(NORTH)),
                        or(condition("name", eq(RED)), condition("name", eq(GREEN)))),
                rows("or, then plain", Set.of("red north", "green north"),
                        or(condition("name", eq(RED)), condition("name", eq(GREEN))),
                        condition("address", eq(NORTH))),
                rows("and, then or, then plain", Set.of("green south"),
                        and(condition("name", matches("clwh-*")), condition("name", ne(BLUE))),
                        or(condition("name", eq(GREEN)), condition("name", eq(BLUE))),
                        condition("address", eq(SOUTH))),
                rows("two on one field", Set.of("green north", "green south", "blue north", "blue south"),
                        condition("name", matches("clwh-*")), condition("name", ne(RED))));
    }

    private static Arguments rows(String name, Set<String> expected, JsonNode... conditions) {
        return Arguments.of(Named.of(name, conditions), expected);
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirRows")
    void findsTheRowsMatchingEveryCondition(JsonNode[] conditions, Set<String> expected) {
        assertEquals(expected, find(query(new JsonFormat(new ObjectMapper())).where(conditions)));
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirRows")
    void conditionsOfSeveralCallsAddUp(JsonNode[] conditions, Set<String> expected) {
        QueryBuilder query = query(new JsonFormat(new ObjectMapper()));
        for (JsonNode condition : conditions) {
            query.where(condition);
        }

        assertEquals(expected, find(query));
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirRows")
    void otherFormatsCarryTheSameConditions(JsonNode[] conditions, Set<String> expected) {
        assertEquals(expected, find(query(new YamlFormat()).where(conditions)));
        assertEquals(expected, find(query(new XmlFormat()).where(conditions)));
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirRows")
    void testClientFindsTheSameRows(JsonNode[] conditions, Set<String> expected) {
        List<Supplier> found = SpeedyTest.mockMvc(mvc).query("Supplier").where(conditions).pageSize(50)
                .execute().expectOk().list(Supplier.class);

        Set<String> labels = new TreeSet<>();
        found.forEach(supplier -> labels.add(label(supplier.getName(), supplier.getAddress())));
        assertEquals(expected, labels);
    }

    private QueryBuilder query(SpeedyFormat format) {
        return Speedy.builder().baseUrl("http://localhost").transport(new MockMvcTransport(mvc)).format(format)
                .build().query("Supplier").pageSize(50);
    }

    private static Set<String> find(QueryBuilder query) {
        Set<String> labels = new TreeSet<>();
        query.execute().raw().forEach(row -> labels.add(label(row.path("name").asText(), row.path("address").asText())));
        return labels;
    }

    private static String label(String name, String address) {
        return name.replace("clwh-", "") + " " + address.replace("clwh-", "");
    }
}

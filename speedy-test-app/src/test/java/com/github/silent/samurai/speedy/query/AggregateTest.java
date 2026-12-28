package com.github.silent.samurai.speedy.query;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.Speedy;
import com.github.silent.samurai.speedy.client.SpeedyAggregateResult;
import com.github.silent.samurai.speedy.client.exception.SpeedyBadRequestException;
import com.github.silent.samurai.speedy.client.format.JsonFormat;
import com.github.silent.samurai.speedy.client.format.SpeedyFormat;
import com.github.silent.samurai.speedy.client.format.XmlFormat;
import com.github.silent.samurai.speedy.client.format.YamlFormat;
import com.github.silent.samurai.speedy.client.test.MockMvcTransport;
import com.github.silent.samurai.speedy.enums.DateUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.condition;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.eq;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.gt;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.gte;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.lt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// {@code POST /{Entity}/$aggregate} against the database of the current profile.
///
/// The invoices of every test carry {@link #run} in {@code notes}, which every request filters by.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class AggregateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final String run = "agg-" + UUID.randomUUID();
    private final List<String[]> created = new ArrayList<>();

    @Autowired
    private MockMvc mvc;

    private Speedy speedy;
    private String anna;
    private String ben;

    @BeforeEach
    void createInvoices() {
        speedy = client(new JsonFormat(new ObjectMapper()));
        anna = customer("anna");
        ben = customer("ben");
        invoice(anna, 10.1, "2026-01-15T10:20:30", "web");
        invoice(anna, 20.2, "2026-01-31T23:59:59", "web");
        invoice(anna, 5, "2026-02-01T00:00:00", "shop");
        invoice(ben, 100, "2026-02-10T12:00:00", "web");
        invoice(ben, 0.7, "2025-12-31T23:30:00", null);
    }

    @AfterEach
    void deleteCreated() {
        for (int i = created.size() - 1; i >= 0; i--) {
            speedy.delete(created.get(i)[0]).key("id", created.get(i)[1]).execute();
        }
    }

    // ---- groups ----

    @Test
    void groupsBySeveralFieldsAndTheMonthOfADate() throws Exception {
        assertJson("""
                {"payload":[
                  {"group":{"createdBy":"web","invoiceDate":"2026-01-01T00:00:00"},"totals":{"total":30.3,"invoices":2}},
                  {"group":{"createdBy":"shop","invoiceDate":"2026-02-01T00:00:00"},"totals":{"total":5,"invoices":1}},
                  {"group":{"createdBy":"web","invoiceDate":"2026-02-01T00:00:00"},"totals":{"total":100,"invoices":1}}],
                 "pageIndex":0,"pageSize":3,"totalCount":3,"totalPages":1}""",
                invoices("""
                        "$where":{"notes":"RUN","invoiceDate":{"$gte":"2026-01-01T00:00:00"}},
                        "$groupBy":[{"field":"createdBy"},{"field":"invoiceDate","unit":"month"}],
                        "$aggregate":{"total":{"function":"sum","field":"paid"},"invoices":{"function":"count"}},
                        "$orderBy":{"invoiceDate":"asc","createdBy":"asc"}"""));
    }

    @Test
    void rowsWithoutAValueFormAGroupOfTheirOwn() throws Exception {
        JsonNode payload = invoices("""
                "$where":{"notes":"RUN"},"$groupBy":[{"field":"createdBy"}],
                "$aggregate":{"total":{"function":"sum","field":"paid"}},"$orderBy":{"total":"asc"}""").path("payload");

        assertJson("""
                [{"group":{"createdBy":null},"totals":{"total":0.7}},
                 {"group":{"createdBy":"shop"},"totals":{"total":5}},
                 {"group":{"createdBy":"web"},"totals":{"total":130.3}}]""", payload);
    }

    @Test
    void groupsByFieldsOfALinkedEntity() throws Exception {
        String body = """
                "$where":{"notes":"RUN"},"$groupBy":[GROUPS],
                "$aggregate":{"total":{"function":"sum","field":"paid"}},"$orderBy":{"total":"asc"}""";

        String byName = body.replace("GROUPS", "{\"field\":\"customer.name\"}");
        assertJson(("""
                [{"group":{"customer":{"name":"anna-RUN"}},"totals":{"total":35.3}},
                 {"group":{"customer":{"name":"ben-RUN"}},"totals":{"total":100.7}}]""").replace("RUN", run),
                invoices(byName).path("payload"));

        // The link itself: as in a list, it shows the key.
        String byLink = body.replace("GROUPS", "{\"field\":\"customer\"}");
        assertJson("[{\"group\":{\"customer\":{\"id\":\"" + anna + "\"}},\"totals\":{\"total\":35.3}},"
                        + "{\"group\":{\"customer\":{\"id\":\"" + ben + "\"}},\"totals\":{\"total\":100.7}}]",
                invoices(byLink).path("payload"));

        String byBoth = body.replace("GROUPS", "{\"field\":\"customer.name\"},{\"field\":\"customer\"}");
        assertJson("{\"customer\":{\"id\":\"" + anna + "\",\"name\":\"anna-" + run + "\"}}",
                invoices(byBoth).path("payload").get(0).path("group"));
    }

    /// Several tables have a column called {@code name} or {@code id}, and one link leads to an entity
    /// with a key of two columns.
    @Test
    void groupsByALinkThatHasAKeyOfSeveralColumns() throws Exception {
        String product = create("Product", Map.of("name", "p-" + run, "category", Map.of("id", "1")));
        String often = create("Supplier", Map.of("name", run, "phoneNo", digits(), "altPhoneNo", digits()));
        String rarely = create("Supplier", Map.of("name", run, "phoneNo", digits(), "altPhoneNo", digits()));
        for (String supplier : List.of(often, rarely)) {
            speedy.create("Order").field("productId", product).field("supplierId", supplier).field("price", 1).execute();
        }
        List<String> shipments = new ArrayList<>();
        for (String supplier : List.of(often, rarely, often)) {
            shipments.add(create("OrderShipment", Map.of("carrier", run,
                    "order", Map.of("productId", product, "supplierId", supplier))));
        }

        JsonNode payload = aggregate("OrderShipment", """
                "$where":{"carrier":"RUN"},"$groupBy":[{"field":"order"},{"field":"returnOrder"}],
                "$aggregate":{"shipments":{"function":"count"}},"$orderBy":{"shipments":"desc"}""").path("payload");

        for (String shipment : shipments) {
            speedy.delete("OrderShipment").key("id", shipment).execute();
        }
        created.removeIf(row -> shipments.contains(row[1]));
        for (String supplier : List.of(often, rarely)) {
            speedy.delete("Order").key("productId", product).key("supplierId", supplier).execute();
        }
        assertJson(("""
                [{"group":{"order":{"productId":"P","supplierId":"OFTEN"},"returnOrder":null},"totals":{"shipments":2}},
                 {"group":{"order":{"productId":"P","supplierId":"RARELY"},"returnOrder":null},"totals":{"shipments":1}}]""")
                .replace("\"P\"", "\"" + product + "\"").replace("OFTEN", often).replace("RARELY", rarely), payload);
    }

    @Test
    void groupsByEnumsAndBooleans() throws Exception {
        create("Task", Map.of("title", run, "priority", "HIGH", "difficulty", 0));
        create("Task", Map.of("title", run, "priority", "HIGH", "difficulty", 2));
        create("Task", Map.of("title", run, "priority", "LOW", "difficulty", 0));
        JsonNode payload = aggregate("Task", """
                "$where":{"title":"RUN"},"$groupBy":[{"field":"priority"}],
                "$aggregate":{"tasks":{"function":"count"},"levels":{"function":"countDistinct","field":"difficulty"}},
                "$orderBy":{"tasks":"desc"}""").path("payload");
        assertJson("""
                [{"group":{"priority":"HIGH"},"totals":{"tasks":2,"levels":2}},
                 {"group":{"priority":"LOW"},"totals":{"tasks":1,"levels":1}}]""", payload);

        payload = aggregate("Task", """
                "$where":{"title":"RUN"},"$groupBy":[{"field":"difficulty"}],
                "$aggregate":{"tasks":{"function":"count"}},"$orderBy":{"tasks":"desc"}""").path("payload");
        assertJson("""
                [{"group":{"difficulty":0},"totals":{"tasks":2}},
                 {"group":{"difficulty":2},"totals":{"tasks":1}}]""", payload);

        String ids = values(Map.of("booleanValue", true), Map.of("booleanValue", false), Map.of("booleanValue", true));
        payload = aggregate("ValueTestEntity", "\"$where\":{\"id\":{\"$in\":[" + ids + "]}},"
                + "\"$groupBy\":[{\"field\":\"booleanValue\"}],\"$aggregate\":{\"n\":{\"function\":\"count\"}},\"$orderBy\":{\"n\":\"desc\"}")
                .path("payload");
        assertJson("""
                [{"group":{"booleanValue":true},"totals":{"n":2}},{"group":{"booleanValue":false},"totals":{"n":1}}]""", payload);
    }

    // ---- periods ----

    /// The 16th of August 2026 is a Sunday, the last day of its week.
    @ParameterizedTest
    @CsvSource({
            "hour,    2026-08-16T13:00:00, 2026-08-17T00:00:00, 2026-12-31T23:00:00",
            "day,     2026-08-16T00:00:00, 2026-08-17T00:00:00, 2026-12-31T00:00:00",
            "week,    2026-08-10T00:00:00, 2026-08-17T00:00:00, 2026-12-28T00:00:00",
            "month,   2026-08-01T00:00:00, 2026-08-01T00:00:00, 2026-12-01T00:00:00",
            "quarter, 2026-07-01T00:00:00, 2026-07-01T00:00:00, 2026-10-01T00:00:00",
            "year,    2026-01-01T00:00:00, 2026-01-01T00:00:00, 2026-01-01T00:00:00"
    })
    void aDateIsGroupedByThePeriodItLiesIn(String unit, String sunday, String monday, String lastDayOfTheYear)
            throws Exception {
        List<String> starts = Stream.of(sunday, monday, lastDayOfTheYear).distinct().toList();
        String ids = values(
                Map.of("localDateTime", "2026-08-16T13:45:10", "zonedDateTime", "2026-08-16T15:45:10+02:00",
                        "instantTime", "2026-08-16T13:45:10Z", "localDate", "2026-08-16"),
                Map.of("localDateTime", "2026-08-17T00:00:00", "zonedDateTime", "2026-08-16T19:00:00-05:00",
                        "instantTime", "2026-08-17T00:00:00Z", "localDate", "2026-08-17"),
                Map.of("localDateTime", "2026-12-31T23:59:59", "zonedDateTime", "2027-01-01T01:59:59+02:00",
                        "instantTime", "2026-12-31T23:59:59Z", "localDate", "2026-12-31"),
                Map.of("booleanValue", true));

        assertEquals(starts, periods(ids, "localDateTime", unit));
        // With a time zone, a period begins and ends in UTC.
        assertEquals(starts.stream().map(start -> start + "Z").toList(), periods(ids, "zonedDateTime", unit));
        assertEquals(starts.stream().map(start -> start + "Z").toList(), periods(ids, "instantTime", unit));
        if (!"hour".equals(unit)) {
            assertEquals(starts.stream().map(start -> start.substring(0, 10)).toList(), periods(ids, "localDate", unit));
        }
    }

    private List<String> periods(String ids, String field, String unit) throws Exception {
        JsonNode payload = aggregate("ValueTestEntity", "\"$where\":{\"id\":{\"$in\":[" + ids + "]},\"" + field
                + "\":{\"$isnotnull\":true}},\"$groupBy\":[{\"field\":\"" + field + "\",\"unit\":\"" + unit + "\"}],"
                + "\"$aggregate\":{\"n\":{\"function\":\"count\"}},\"$orderBy\":{\"" + field + "\":\"asc\"}").path("payload");
        List<String> starts = new ArrayList<>();
        int rows = 0;
        for (JsonNode row : payload) {
            starts.add(row.path("group").path(field).asText());
            rows += row.path("totals").path("n").asInt();
        }
        assertEquals(3, rows, field);
        return starts;
    }

    @Test
    void aRowWithoutADateFormsAGroupWithoutAPeriod() throws Exception {
        String ids = values(Map.of("localDateTime", "2026-08-16T13:45:10"), Map.of("booleanValue", true));
        for (String unit : List.of("hour", "day", "week", "month", "quarter", "year")) {
            JsonNode payload = aggregate("ValueTestEntity", "\"$where\":{\"id\":{\"$in\":[" + ids + "]}},"
                    + "\"$groupBy\":[{\"field\":\"localDateTime\",\"unit\":\"" + unit + "\"}],"
                    + "\"$aggregate\":{\"filled\":{\"function\":\"count\",\"field\":\"localDateTime\"}},"
                    + "\"$orderBy\":{\"filled\":\"asc\"}").path("payload");
            assertEquals(2, payload.size(), unit);
            assertTrue(payload.get(0).path("group").path("localDateTime").isNull(), unit);
        }
    }

    // ---- numbers ----

    @Test
    void calculatesEveryFunction() throws Exception {
        assertJson("""
                {"rows":5,"filled":4,"different":2,"total":136,"average":27.2,"smallest":0.7,"largest":100}""",
                invoices("""
                        "$where":{"notes":"RUN"},
                        "$aggregate":{
                          "rows":{"function":"count"},
                          "filled":{"function":"count","field":"createdBy"},
                          "different":{"function":"countDistinct","field":"createdBy"},
                          "total":{"function":"sum","field":"paid"},
                          "average":{"function":"avg","field":"paid"},
                          "smallest":{"function":"min","field":"paid"},
                          "largest":{"function":"max","field":"paid"}}""").path("payload").get(0).path("totals"));
    }

    /// A database may calculate with integers as integers, where the average of 1 and 2 is 1.
    @Test
    void decimalsAndIntegersAreNotRounded() throws Exception {
        person(18, "10.10", 1);
        person(19, "20.25", 2);
        assertJson("""
                {"pay":30.35,"averagePay":15.175,"highest":20.25,"score":3,"averageScore":1.5,"age":37}""",
                aggregate("AnnotatedPerson", """
                        "$where":{"website":"https://example.com/RUN"},
                        "$aggregate":{
                          "pay":{"function":"sum","field":"salary"},
                          "averagePay":{"function":"avg","field":"salary"},
                          "highest":{"function":"max","field":"salary"},
                          "score":{"function":"sum","field":"score"},
                          "averageScore":{"function":"avg","field":"score"},
                          "age":{"function":"sum","field":"age"}}""").path("payload").get(0).path("totals"));
    }

    @Test
    void withoutGroupsThereIsOneNumberForAllRows() throws Exception {
        assertJson("""
                {"payload":[{"group":{},"totals":{"n":5}}],"pageIndex":0,"pageSize":1,"totalCount":1,"totalPages":1}""",
                invoices("\"$where\":{\"notes\":\"RUN\"},\"$aggregate\":{\"n\":{\"function\":\"count\"}}"));
    }

    @Test
    void withoutRowsThereIsNothingToAddUp() throws Exception {
        String nothing = "\"$where\":{\"notes\":\"none-RUN\"},"
                + "\"$aggregate\":{\"n\":{\"function\":\"count\"},\"total\":{\"function\":\"sum\",\"field\":\"paid\"}}";

        assertJson("[{\"group\":{},\"totals\":{\"n\":0,\"total\":null}}]", invoices(nothing).path("payload"));
        assertJson("{\"payload\":[],\"pageIndex\":0,\"pageSize\":0,\"totalCount\":0,\"totalPages\":0}",
                invoices(nothing + ",\"$groupBy\":[{\"field\":\"createdBy\"}]"));
    }

    // ---- $having ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"total\":{\"$gt\":5}}                                                    | web",
            "{\"total\":{\"$gte\":5}}                                                   | shop,web",
            "{\"total\":{\"$lt\":5}}                                                    | null",
            "{\"total\":{\"$lte\":5.0}}                                                 | null,shop",
            "{\"n\":1}                                                                  | null,shop",
            "{\"n\":{\"$ne\":1}}                                                        | web",
            "{\"n\":{\"$gt\":2.5}}                                                      | web",
            "{\"n\":{\"$lt\":0.5}}                                                      | ''",
            "{\"total\":{\"$gt\":1},\"n\":1}                                            | shop",
            "{\"$or\":[{\"total\":{\"$lt\":1}},{\"n\":3}]}                              | null,web",
            "{\"$and\":[{\"total\":{\"$gt\":1}},{\"total\":{\"$lt\":100.5}}]}           | shop",
            "{\"$or\":[{\"n\":3},{\"$and\":[{\"n\":1},{\"total\":{\"$gt\":1}}]}]}       | shop,web",
            "{\"total\":{\"$gt\":5,\"$lt\":null},\"n\":null}                            | web",
            "{}                                                                         | null,shop,web",
            "null                                                                       | null,shop,web"
    })
    void havingDecidesWhichGroupsAreReturned(String having, String expected) throws Exception {
        JsonNode response = invoices("""
                "$where":{"notes":"RUN"},"$groupBy":[{"field":"createdBy"}],
                "$aggregate":{"total":{"function":"sum","field":"paid"},"n":{"function":"count"}},
                "$orderBy":{"total":"asc"},"$having":""" + having);
        List<String> groups = new ArrayList<>();
        response.path("payload").forEach(row -> groups.add(row.path("group").path("createdBy").asText("null")));

        assertEquals(expected, String.join(",", groups));
        assertEquals(groups.size(), response.path("totalCount").asInt());
    }

    // ---- order and pages ----

    /// Every total is the same here, so the order asked for does not tell the groups apart.
    @Test
    void everyGroupIsOnExactlyOnePage() throws Exception {
        List<String> months = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode response = invoices("""
                    "$where":{"notes":"RUN"},
                    "$groupBy":[{"field":"createdBy"},{"field":"invoiceDate","unit":"day"}],
                    "$aggregate":{"n":{"function":"count"}},"$orderBy":{"n":"desc"},"$page":{"$index":PAGE,"$size":2}"""
                    .replace("PAGE", String.valueOf(page)));
            assertEquals(5, response.path("totalCount").asInt());
            assertEquals(3, response.path("totalPages").asInt());
            assertEquals(page, response.path("pageIndex").asInt());
            assertEquals(page == 2 ? 1 : 2, response.path("pageSize").asInt());
            response.path("payload").forEach(row -> months.add(row.path("group").toString()));
        }
        assertEquals(5, months.stream().distinct().count(), months.toString());

        JsonNode afterTheLast = invoices("""
                "$where":{"notes":"RUN"},"$groupBy":[{"field":"createdBy"}],
                "$aggregate":{"n":{"function":"count"}},"$having":{"n":{"$gt":0}},"$page":{"$index":7,"$size":2}""");
        assertEquals(0, afterTheLast.path("payload").size());
        assertEquals(3, afterTheLast.path("totalCount").asInt());
    }

    @Test
    void sortsByAFieldOfALinkedEntity() throws Exception {
        for (String name : List.of("customer.name", "Customer.name")) {
            JsonNode payload = invoices("""
                    "$where":{"notes":"RUN"},"$groupBy":[{"field":"customer.name"}],
                    "$aggregate":{"n":{"function":"count"}},"$orderBy":{"NAME":"desc"}""".replace("NAME", name)).path("payload");
            assertEquals("ben-" + run, payload.get(0).path("group").path("customer").path("name").asText());
        }
    }

    // ---- request ----

    /// What generated clients send: no {@code $}, and null for everything that was not set.
    @Test
    void nullsCountAsNotSent() throws Exception {
        assertJson("[{\"group\":{\"createdBy\":\"shop\"},\"totals\":{\"n\":1}}]", invoices("""
                "from":null,"where":{"notes":"RUN","createdBy":"shop"},"groupBy":[{"field":"createdBy","unit":null},null],
                "aggregate":{"n":{"function":"count","field":null},"unused":null},"having":null,
                "orderBy":{"n":null},"page":{"index":null,"size":null}""").path("payload"));
    }

    static Stream<Arguments> refusedRequests() {
        String count = "\"$aggregate\":{\"n\":{\"function\":\"count\"}}";
        return Stream.of(
                Arguments.of("\"$groupBy\":[{\"field\":\"createdBy\"}]", "$aggregate must name at least one number"),
                Arguments.of("\"$grupBy\":[]," + count, "Unknown clause '$grupBy'"),
                Arguments.of("\"$groupBy\":[\"createdBy\"]," + count, "$groupBy must be an array of objects"),
                Arguments.of("\"$groupBy\":[{\"field\":\"createdBy\",\"size\":\"1\"}]," + count, "Unknown property 'size'"),
                Arguments.of("\"$groupBy\":[{\"field\":\"createdBy\"},{\"field\":\"createdBy\"}]," + count, "more than once"),
                Arguments.of("\"$groupBy\":[{\"field\":\"createdBy\",\"unit\":\"month\"}]," + count, "'createdBy' has no date"),
                Arguments.of("\"$groupBy\":[{\"field\":\"invoiceDate\",\"unit\":\"decade\"}]," + count, "Unknown unit 'decade'"),
                Arguments.of("\"$aggregate\":{\"n\":{\"function\":\"median\",\"field\":\"paid\"}}", "Unknown function 'median'"),
                Arguments.of("\"$aggregate\":{\"n\":{\"function\":\"sum\"}}", "needs a field"),
                Arguments.of("\"$aggregate\":{\"n\":{\"function\":\"sum\",\"field\":\"notes\"}}", "'notes' is not a number"),
                Arguments.of("\"$aggregate\":{\"n\":{\"function\":\"max\",\"field\":\"invoiceDate\"}}", "'invoiceDate' is not a number"),
                Arguments.of("\"$aggregate\":{\"n\":{\"function\":\"sum\",\"field\":\"customer\"}}", "'customer' is not a number"),
                Arguments.of("\"$aggregate\":{\"a-b\":{\"function\":\"count\"}}", "'a-b' cannot be a name"),
                Arguments.of("\"$groupBy\":[{\"field\":\"createdBy\"}],\"$aggregate\":{\"createdBy\":{\"function\":\"count\"}}",
                        "'createdBy' is a field in $groupBy"),
                Arguments.of(count + ",\"$having\":{\"paid\":1}", "'paid' in $having is not a name in $aggregate"),
                Arguments.of(count + ",\"$having\":{\"n\":\"1\"}", "expected a number"),
                Arguments.of(count + ",\"$having\":{\"n\":{\"$gt\":1e999999999}}", "too many digits"),
                Arguments.of(count + ",\"$having\":{\"n\":{\"$in\":[1]}}", "'$in' cannot be used in $having"),
                Arguments.of(count + ",\"$having\":{\"n\":{\"$gt\":1,\"$lt\":5}}", "multiple operators"),
                Arguments.of(count + ",\"$having\":{\"$or\":[{\"n\":1}],\"n\":2}", "$or/$and must be the only key"),
                Arguments.of(count + ",\"$orderBy\":{\"paid\":\"asc\"}", "Groups can only be sorted by n"),
                Arguments.of(count + ",\"$page\":{\"$size\":100000}", "exceeds maximum"),
                Arguments.of("\"$where\":{\"paid\":{\"$matches\":\"1*\"}}," + count, "paid"));
    }

    @ParameterizedTest
    @MethodSource("refusedRequests")
    void aRequestThatMakesNoSenseIsRefused(String body, String message) throws Exception {
        MockHttpServletResponse response = send("Invoice", body);
        assertEquals(400, response.getStatus(), response.getContentAsString());
        String actual = MAPPER.readTree(response.getContentAsString()).path("message").asText();
        assertTrue(actual.contains(message), actual);
    }

    @Test
    void aFieldHasToSuitWhatItIsUsedFor() throws Exception {
        String count = ",\"$aggregate\":{\"n\":{\"function\":\"count\"}}";
        assertEquals(400, send("ValueTestEntity", "\"$groupBy\":[{\"field\":\"localDate\",\"unit\":\"hour\"}]" + count).getStatus());
        assertEquals(404, send("Invoice", "\"$groupBy\":[{\"field\":\"nope\"}]" + count).getStatus());
        assertEquals(400, send("OrderShipment",
                "\"$aggregate\":{\"n\":{\"function\":\"countDistinct\",\"field\":\"order\"}}").getStatus());
    }

    // ---- Java client ----

    static Stream<Arguments> formats() {
        return Stream.of(
                Arguments.of(Named.of("JSON", new JsonFormat(new ObjectMapper()))),
                Arguments.of(Named.of("YAML", new YamlFormat())),
                Arguments.of(Named.of("XML", new XmlFormat())));
    }

    @ParameterizedTest
    @MethodSource("formats")
    void theJavaClientReadsGroupsInEveryFormat(SpeedyFormat format) {
        SpeedyAggregateResult result = client(format).aggregate("Invoice")
                .where(condition("notes", eq(run)))
                .where(condition("invoiceDate", gte("2026-01-01T00:00:00")), condition("invoiceDate", lt("2027-01-01T00:00:00")))
                .groupBy("customer.name")
                .groupBy("invoiceDate", DateUnit.QUARTER)
                .sum("total", "paid")
                .count("invoices")
                .having(condition("total", gt(35.25)))
                .orderByDesc("total")
                .execute();

        assertEquals(2, result.totalCount());
        SpeedyAggregateResult.Row ben = result.rows().get(0);
        assertEquals("ben-" + run, ben.group("customer.name").asText());
        assertEquals("2026-01-01T00:00:00", ben.group("invoiceDate").asText());
        assertEquals(0, new BigDecimal("100").compareTo(ben.total("total")));
        assertEquals(0, new BigDecimal("35.3").compareTo(result.rows().get(1).total("total")));
        assertEquals(3, result.rows().get(1).total("invoices").intValue());

        // One group with a single linked field: the shape that XML can mistake for a list.
        SpeedyAggregateResult single = client(format).aggregate("Invoice")
                .where(condition("notes", eq(run)), condition("customer.name", eq("anna-" + run)))
                .groupBy("customer.name").sum("due", "dueAmount").sum("total", "paid").execute();
        assertEquals("anna-" + run, single.rows().get(0).group("customer.name").asText());

        SpeedyAggregateResult nothing = client(format).aggregate("Invoice")
                .where(condition("notes", eq("none"))).sum("total", "paid").execute();
        assertNull(nothing.rows().get(0).total("total"));
        assertEquals(0, client(format).aggregate("Invoice").where(condition("notes", eq("none")))
                .groupBy("createdBy").count("n").execute().rows().size());

        SpeedyBadRequestException refused = assertThrows(SpeedyBadRequestException.class,
                () -> client(format).aggregate("Invoice").sum("total", "notes").execute());
        assertTrue(refused.getMessage().contains("'notes' is not a number"), refused.getMessage());
    }

    /// More conditions than the levels of nesting the server allows.
    @Test
    void theJavaClientSendsManyConditions() {
        SpeedyAggregateResult result = speedy.aggregate("Invoice")
                .where(condition("notes", eq(run)))
                .where(condition("paid", gt(1)), condition("paid", gt(2)), condition("paid", gt(3)))
                .where(condition("paid", lt(99)), condition("paid", lt(98)), condition("paid", lt(97)))
                .count("n")
                .having(condition("n", gt(0)), condition("n", gt(1)), condition("n", gt(2)))
                .having(condition("n", lt(9)), condition("n", lt(8)), condition("n", lt(7)))
                .execute();

        assertEquals(3, result.rows().get(0).total("n").intValue());
    }

    // ---- helpers ----

    private Speedy client(SpeedyFormat format) {
        return Speedy.builder().baseUrl("http://localhost").transport(new MockMvcTransport(mvc)).format(format).build();
    }

    private String create(String entity, Map<String, Object> fields) {
        var builder = speedy.create(entity);
        fields.forEach(builder::field);
        String id = builder.execute().firstRaw().path("id").asText();
        created.add(new String[]{entity, id});
        return id;
    }

    private String customer(String name) {
        return create("Customer", Map.of("name", name + "-" + run, "phoneNo", digits(), "altPhoneNo", digits()));
    }

    private static String digits() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 10_000_000_000L));
    }

    private void invoice(String customer, double paid, String date, String createdBy) {
        Map<String, Object> fields = new java.util.HashMap<>(Map.of("customer", Map.of("id", customer), "paid", paid,
                "discount", 0, "adjustment", 0, "dueAmount", 1, "notes", run, "invoiceDate", date));
        if (createdBy != null) {
            fields.put("createdBy", createdBy);
        }
        create("Invoice", fields);
    }

    private void person(int age, String salary, int score) {
        create("AnnotatedPerson", Map.ofEntries(Map.entry("name", "Anna"), Map.entry("age", age),
                Map.entry("email", "a@example.com"), Map.entry("code", "ABC12"), Map.entry("salary", new BigDecimal(salary)),
                Map.entry("score", score), Map.entry("debt", -1), Map.entry("overdraft", 0), Map.entry("rating", 1),
                Map.entry("precisionVal", 1), Map.entry("website", "https://example.com/" + run)));
    }

    /// Creates rows without a text to find them by, and returns their quoted ids.
    @SafeVarargs
    private String values(Map<String, Object>... rows) {
        List<String> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            ids.add("\"" + create("ValueTestEntity", row) + "\"");
        }
        return String.join(",", ids);
    }

    private JsonNode invoices(String body) throws Exception {
        return aggregate("Invoice", body);
    }

    private JsonNode aggregate(String entity, String body) throws Exception {
        MockHttpServletResponse response = send(entity, body);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return MAPPER.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse send(String entity, String body) throws Exception {
        return mvc.perform(post("/speedy/v1/" + entity + "/$aggregate").contentType(MediaType.APPLICATION_JSON)
                .content("{" + body.replace("RUN", run) + "}")).andReturn().getResponse();
    }

    /// Compares numbers by value: 5 and 5.0 are the same.
    private static void assertJson(String expected, JsonNode actual) throws Exception {
        JsonNode wanted = MAPPER.readTree(expected);
        boolean same = wanted.equals((a, b) -> a.isNumber() && b.isNumber()
                ? a.decimalValue().compareTo(b.decimalValue()) : a.equals(b) ? 0 : 1, actual);
        assertTrue(same, () -> "expected: " + wanted + "\nactual:   " + actual);
    }
}

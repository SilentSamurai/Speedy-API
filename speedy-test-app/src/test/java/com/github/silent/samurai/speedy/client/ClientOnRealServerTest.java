package com.github.silent.samurai.speedy.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.builder.QueryBuilder;
import com.github.silent.samurai.speedy.client.exception.SpeedyBadRequestException;
import com.github.silent.samurai.speedy.client.exception.SpeedyConnectionException;
import com.github.silent.samurai.speedy.client.exception.SpeedyException;
import com.github.silent.samurai.speedy.client.exception.SpeedyNotFoundException;
import com.github.silent.samurai.speedy.client.format.JsonFormat;
import com.github.silent.samurai.speedy.client.format.SpeedyFormat;
import com.github.silent.samurai.speedy.client.format.XmlFormat;
import com.github.silent.samurai.speedy.client.format.YamlFormat;
import com.github.silent.samurai.speedy.client.spring.RestTemplateTransport;
import com.github.silent.samurai.speedy.client.test.MockMvcTransport;
import com.github.silent.samurai.speedy.client.transport.JdkHttpTransport;
import com.github.silent.samurai.speedy.client.transport.SpeedyTransport;
import com.github.silent.samurai.speedy.entity.Category;
import com.github.silent.samurai.speedy.entity.PkUuidTest;
import com.github.silent.samurai.speedy.entity.Product;
import com.github.silent.samurai.speedy.entity.Task;
import com.github.silent.samurai.speedy.entity.TaskPriority;
import com.github.silent.samurai.speedy.entity.ValueTestEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Every method of the Java client against a running server, with each transport and wire format. The unit
/// tests of the client make up the answers of the server, so they cannot tell whether a request is one the
/// server knows.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class ClientOnRealServerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    /// Starts the name of every row of a test, so that it finds only its own.
    private final String prefix = "real-server-" + System.nanoTime() + "-";

    static Stream<Arguments> clients() {
        return Stream.of("JDK", "RestTemplate", "MockMvc")
                .flatMap(transport -> Stream.of("JSON", "YAML", "XML").map(format -> Arguments.of(transport, format)));
    }

    @AfterEach
    void removeRows() {
        Speedy speedy = client("JDK", "JSON");
        for (String entity : List.of("Product", "Category")) {
            List<ObjectNode> keys = new ArrayList<>();
            speedy.query(entity).where(condition("name", matches(prefix + "*"))).select("id").pageSize(100).execute()
                    .raw().forEach(row -> keys.add((ObjectNode) row));
            if (!keys.isEmpty()) {
                speedy.deleteMany(entity, keys);
            }
        }
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void count(String transport, String format) {
        Speedy speedy = client(transport, format);
        createCategories(speedy, "a", "b", "c");

        assertThat(mine(speedy).count()).isEqualTo(3);
        assertThat(mine(speedy).where(condition("name", ne(prefix + "a"))).count()).isEqualTo(2);
        assertThat(speedy.query("Category").where(condition("name", eq(prefix + "none"))).count()).isZero();
        assertThat(speedy.query("Category").count()).isGreaterThanOrEqualTo(3);

        QueryBuilder page = mine(speedy).select("name").orderByDesc("name").pageSize(2).pageNo(1);
        assertThat(page.count()).isEqualTo(3);
        assertThat(names(page.execute())).containsExactly("a");
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void conditions(String transport, String format) {
        Speedy speedy = client(transport, format);
        createCategories(speedy, "a", "b", "c", "d");
        String a = prefix + "a";
        String b = prefix + "b";
        String c = prefix + "c";

        assertThat(found(speedy, eq(a))).containsExactly("a");
        assertThat(found(speedy, ne(a))).containsExactly("b", "c", "d");
        assertThat(found(speedy, gt(b))).containsExactly("c", "d");
        assertThat(found(speedy, gte(b))).containsExactly("b", "c", "d");
        assertThat(found(speedy, lt(b))).containsExactly("a");
        assertThat(found(speedy, lte(b))).containsExactly("a", "b");
        assertThat(found(speedy, in(a, c))).containsExactly("a", "c");
        assertThat(found(speedy, in(a))).containsExactly("a");
        assertThat(found(speedy, nin(a, c))).containsExactly("b", "d");
        assertThat(found(speedy, between(b, c))).containsExactly("b", "c");
        assertThat(found(speedy, contains(prefix))).containsExactly("a", "b", "c", "d");
        assertThat(found(speedy, isnotnull())).containsExactly("a", "b", "c", "d");
        assertThat(found(speedy, isnull())).isEmpty();
        assertThat(found(speedy, or(eq(a), eq(b)))).containsExactly("a", "b");
        assertThat(found(speedy, and(gt(a), lt(c)))).containsExactly("b");

        assertThat(names(mine(speedy).where(or(condition("name", eq(a)), condition("name", eq(c)))).execute()))
                .containsExactlyInAnyOrder("a", "c");
        assertThat(names(mine(speedy).where(or(condition("name", eq(a)))).execute())).containsExactly("a");
        assertThat(names(mine(speedy).where(and(condition("name", eq(a)))).execute())).containsExactly("a");
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void sortingPagingAndSelection(String transport, String format) {
        Speedy speedy = client(transport, format);
        List<String> ids = createCategories(speedy, "a", "b", "c");

        SpeedyResult page = mine(speedy).orderByDesc("name").orderByAsc("id").pageSize(2).pageNo(1).execute();
        assertThat(names(page)).containsExactly("a");
        assertThat(List.of(page.pageIndex(), page.totalPages())).containsExactly(1, 2);
        assertThat(page.totalCount()).isEqualTo(3);

        assertThat(fieldNames(mine(speedy).select("name").execute())).containsExactly("name");
        assertThat(fieldNames(mine(speedy).select("name").select("id").execute())).containsExactlyInAnyOrder("name", "id");
        assertThat(fieldNames(speedy.get("Category").key("id", ids.get(0)).select("name").execute()))
                .containsExactly("name");
        assertThat(speedy.get("Category").pageSize(2).pageNo(1).execute().pageIndex()).isEqualTo(1);

        SpeedyResult nothing = speedy.query("Category").where(condition("name", eq(prefix + "none"))).execute();
        assertThat(nothing.isEmpty()).isTrue();
        assertThat(nothing.firstOptional(Category.class)).isEmpty();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void writes(String transport, String format) {
        Speedy speedy = client(transport, format);
        List<String> ids = createCategories(speedy, "a", "b");
        String a = ids.get(0);
        String b = ids.get(1);

        speedy.update("Category").key("id", a).field("name", prefix + "a1").execute();
        assertThat(nameOf(speedy, a)).isEqualTo("a1");
        speedy.replace("Category").key("id", a).field("name", prefix + "a2").execute();
        assertThat(nameOf(speedy, a)).isEqualTo("a2");

        speedy.updateMany("Category", List.of(category(a, "a3"), category(b, "b3")));
        assertThat(List.of(nameOf(speedy, a), nameOf(speedy, b))).containsExactly("a3", "b3");
        speedy.updateMany("Category").items(List.of(category(b, "b4"))).execute();
        assertThat(nameOf(speedy, b)).isEqualTo("b4");
        speedy.replaceMany("Category", List.of(category(a, "a5"), category(b, "b5")));
        assertThat(List.of(nameOf(speedy, a), nameOf(speedy, b))).containsExactly("a5", "b5");
        speedy.replaceMany("Category").items(List.of(category(b, "b6"))).execute();
        assertThat(nameOf(speedy, b)).isEqualTo("b6");

        speedy.delete("Category").key("id", a).execute();
        assertThat(mine(speedy).count()).isEqualTo(1);
        speedy.deleteMany("Category").items(List.of(JSON.createObjectNode().put("id", b))).execute();
        assertThat(mine(speedy).count()).isZero();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void textArrivesAsItIs(String transport, String format) {
        Speedy speedy = client(transport, format);
        String id = createCategories(speedy, "a").get(0);

        for (String text : List.of("<a> & \"b\" 'c'", "\u00e9\u4e16", "two  spaces", "a: b # c", "007", "true", "1e3")) {
            speedy.update("Category").key("id", id).field("name", prefix + text).execute();
            assertThat(nameOf(speedy, id)).isEqualTo(text);
            assertThat(found(speedy, eq(prefix + text))).containsExactly(text);
        }
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void javaValues(String transport, String format) {
        Speedy speedy = client(transport, format);
        Map<String, Object> values = Map.of(
                "localDate", LocalDate.of(2026, 2, 3),
                "localDateTime", LocalDateTime.of(2026, 2, 3, 4, 5, 6),
                "localTime", LocalTime.of(4, 5, 6),
                "instantTime", Instant.parse("2026-02-03T04:05:06Z"),
                "zonedDateTime", ZonedDateTime.of(2026, 2, 3, 4, 5, 6, 0, ZoneId.of("Europe/Paris")),
                "booleanValue", true,
                "doubleValue", new BigDecimal("12.5"));
        var create = speedy.create("ValueTestEntity");
        values.forEach(create::field);
        String id = idOf(create.execute());
        try {
            ValueTestEntity row = speedy.get("ValueTestEntity").key("id", id).execute().first(ValueTestEntity.class);
            assertThat(row.getLocalDate()).isEqualTo(values.get("localDate"));
            assertThat(row.getLocalDateTime()).isEqualTo(values.get("localDateTime"));
            assertThat(row.getLocalTime()).isEqualTo(values.get("localTime"));
            assertThat(row.getInstantTime()).isEqualTo(values.get("instantTime"));
            assertThat(row.getZonedDateTime().toInstant()).isEqualTo(Instant.parse("2026-02-03T03:05:06Z"));
            assertThat(row.getBooleanValue()).isTrue();
            assertThat(row.getDoubleValue()).isEqualTo(12.5);

            values.forEach((field, value) -> {
                assertThat(speedy.query("ValueTestEntity").where(condition("id", eq(id)), condition(field, eq(value)))
                        .count()).as("query " + field).isEqualTo(1);
                assertThat(speedy.get("ValueTestEntity").key("id", id).key(field, value).execute().size())
                        .as("get " + field).isEqualTo(1);
            });
            LocalDate day = LocalDate.of(2026, 2, 3);
            assertThat(speedy.query("ValueTestEntity").where(condition("id", eq(id)),
                    condition("localDate", between(day.minusDays(1), day.plusDays(1))),
                    condition("localDate", in(day, day.plusDays(9)))).count()).isEqualTo(1);

            speedy.update("ValueTestEntity").key("id", id).field("localDate", day.plusDays(1)).execute();
            assertThat(speedy.get("ValueTestEntity").key("id", id).execute().first(ValueTestEntity.class).getLocalDate())
                    .isEqualTo(day.plusDays(1));
            speedy.replace("ValueTestEntity").key("id", id).field("localDate", null).field("booleanValue", false).execute();
            assertThat(speedy.query("ValueTestEntity").where(condition("id", eq(id)), condition("localDate", isnull()),
                    condition("localTime", eq(null)), condition("booleanValue", eq(false))).count()).isEqualTo(1);
        } finally {
            speedy.delete("ValueTestEntity").key("id", id).execute();
        }
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void enumsAndUuids(String transport, String format) {
        Speedy speedy = client(transport, format);
        UUID task = UUID.fromString(idOf(speedy.create("Task").field("title", prefix + "task")
                .field("priority", TaskPriority.HIGH).field("difficulty", 1).execute()));
        assertThat(speedy.query("Task").where(condition("id", eq(task)), condition("priority", in(TaskPriority.HIGH)))
                .execute().first(Task.class).getPriority()).isEqualTo(TaskPriority.HIGH);
        speedy.delete("Task").key("id", task).execute();

        UUID row = UUID.fromString(idOf(speedy.create("PkUuidTest").field("name", prefix + "uuid").execute()));
        speedy.update("PkUuidTest").key("id", row).field("description", "changed").execute();
        assertThat(speedy.get("PkUuidTest").key("id", row).execute().first(PkUuidTest.class).getDescription())
                .isEqualTo("changed");
        speedy.delete("PkUuidTest").key("id", row).execute();
        assertThat(speedy.query("PkUuidTest").where(condition("id", eq(row))).count()).isZero();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void linkedEntities(String transport, String format) {
        Speedy speedy = client(transport, format);
        String category = createCategories(speedy, "a").get(0);
        String product = idOf(speedy.create("Product").field("name", prefix + "p").field("category.id", category).execute());

        assertThat(speedy.get("Product").key("category.id", category).execute().size()).isEqualTo(1);
        assertThat(speedy.query("Product").where(condition("category.name", eq(prefix + "a"))).count()).isEqualTo(1);
        assertThat(speedy.query("Product").where(condition("id", eq(product)), condition("name", eq("$description")))
                .count()).isZero();
        for (SpeedyResult expanded : List.of(
                speedy.get("Product").key("id", product).expand("Category").execute(),
                speedy.query("Product").where(condition("id", eq(product))).expand("Category").execute())) {
            assertThat(expanded.first(Product.class).getCategory().getName()).isEqualTo(prefix + "a");
        }
        assertThat(speedy.query("Inventory").expand("Product").expand("Product.Category").pageSize(1).execute()
                .firstRaw().at("/product/category/name").asText()).isNotEmpty();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("clients")
    void aggregatesMetadataAndErrors(String transport, String format) {
        Speedy speedy = client(transport, format);
        createCategories(speedy, "a", "b");

        assertThat(speedy.aggregate("Category").where(condition("name", contains(prefix))).count("rows").execute()
                .rows().get(0).total("rows")).isEqualByComparingTo("2");
        assertThat(speedy.metadata()).anyMatch(entity -> "Category".equals(entity.path("name").asText()));

        assertThatThrownBy(() -> speedy.create("Category").field("name", "").execute())
                .isInstanceOf(SpeedyBadRequestException.class);
        assertThatThrownBy(() -> speedy.update("Category").key("id", prefix).field("name", prefix).execute())
                .isInstanceOf(SpeedyNotFoundException.class);
        assertThatThrownBy(() -> speedy.query("Category").where(condition("nmae", eq("x"))).count())
                .isInstanceOf(SpeedyException.class).hasMessageContaining("nmae");
    }

    @Test
    void aServerThatIsNotThereIsAConnectionException() {
        for (SpeedyTransport transport : List.of(new JdkHttpTransport(), new RestTemplateTransport())) {
            Speedy speedy = Speedy.builder().baseUrl("http://localhost:1").transport(transport).build();

            assertThatThrownBy(() -> speedy.get("Category").execute()).isInstanceOf(SpeedyConnectionException.class);
            assertThatThrownBy(() -> speedy.query("Category").count()).isInstanceOf(SpeedyConnectionException.class);
            assertThatThrownBy(speedy::metadata).isInstanceOf(SpeedyConnectionException.class);
        }
    }

    /// The request factory that a plain `new RestTemplate()` has.
    @Test
    void aRestTemplateThatCannotPatchSaysWhatToDo() {
        Speedy speedy = Speedy.builder().baseUrl("http://localhost:" + port)
                .transport(new RestTemplateTransport(new RestTemplate(new SimpleClientHttpRequestFactory()))).build();
        String id = createCategories(speedy, "a").get(0);

        assertThatThrownBy(() -> speedy.update("Category").key("id", id).field("name", prefix + "b").execute())
                .isInstanceOf(SpeedyConnectionException.class)
                .hasMessageContaining("JdkClientHttpRequestFactory");
    }

    private Speedy client(String transport, String format) {
        return Speedy.builder().baseUrl("http://localhost:" + port)
                .transport(switch (transport) {
                    case "JDK" -> new JdkHttpTransport();
                    case "RestTemplate" -> new RestTemplateTransport();
                    default -> new MockMvcTransport(mockMvc);
                })
                .format(wireFormat(format))
                .build();
    }

    private static SpeedyFormat wireFormat(String format) {
        return switch (format) {
            case "YAML" -> new YamlFormat();
            case "XML" -> new XmlFormat();
            default -> new JsonFormat(new ObjectMapper()); // knows no dates, so the client must convert them
        };
    }

    private List<String> createCategories(Speedy speedy, String... names) {
        List<String> ids = new ArrayList<>();
        List<ObjectNode> rest = new ArrayList<>();
        ids.add(idOf(speedy.create("Category").field("name", prefix + names[0]).execute()));
        for (int i = 1; i < names.length; i++) {
            rest.add(JSON.createObjectNode().put("name", prefix + names[i]));
        }
        if (!rest.isEmpty()) {
            speedy.createMany("Category", rest).raw().forEach(row -> ids.add(row.get("id").asText()));
        }
        return ids;
    }

    private ObjectNode category(String id, String name) {
        return JSON.createObjectNode().put("id", id).put("name", prefix + name);
    }

    private QueryBuilder mine(Speedy speedy) {
        return speedy.query("Category").where(condition("name", matches(prefix + "*")));
    }

    private List<String> found(Speedy speedy, JsonNode operator) {
        return names(mine(speedy).where(condition("name", operator)).orderByAsc("name").execute());
    }

    private String nameOf(Speedy speedy, String id) {
        return names(speedy.get("Category").key("id", id).execute()).get(0);
    }

    private List<String> names(SpeedyResult result) {
        return result.list(Category.class).stream().map(row -> row.getName().substring(prefix.length())).toList();
    }

    private static List<String> fieldNames(SpeedyResult result) {
        List<String> names = new ArrayList<>();
        result.firstRaw().fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String idOf(SpeedyResult result) {
        return result.firstRaw().get("id").asText();
    }
}

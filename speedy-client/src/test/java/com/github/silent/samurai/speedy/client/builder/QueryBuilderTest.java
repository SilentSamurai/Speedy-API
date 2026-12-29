package com.github.silent.samurai.speedy.client.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.client.SpeedyResult;
import com.github.silent.samurai.speedy.client.internal.PathBuilder;
import com.github.silent.samurai.speedy.client.internal.RequestSender;
import com.github.silent.samurai.speedy.client.internal.ResponseParser;
import com.github.silent.samurai.speedy.client.transport.SpeedyRawResponse;
import com.github.silent.samurai.speedy.client.transport.SpeedyRequest;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
import static org.junit.jupiter.api.Assertions.*;

class QueryBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PathBuilder paths = new PathBuilder("http://localhost:8080", "/speedy/v1/");
    private final ResponseParser parser = new ResponseParser(mapper);

    @Test
    void whereShouldAddConditionToBody() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedBody.set(request.body());
            return new SpeedyRawResponse(200, Collections.emptyMap(),
                    "{\"payload\":[],\"pageIndex\":0,\"pageSize\":10}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.where(condition("active", eq(true))).execute();

        assertTrue(capturedBody.get().contains("$from"));
        assertTrue(capturedBody.get().contains("$where"));
        assertTrue(capturedBody.get().contains("active"));
    }

    static Stream<Arguments> conditionsAndTheirWhere() {
        return Stream.of(
                where("plain conditions on different fields",
                        "{'active':{'$eq':true},'age':{'$gte':18}}",
                        condition("active", eq(true)), condition("age", gte(18))),
                where("or alone",
                        "{'$or':[{'role':{'$eq':'a'}},{'role':{'$eq':'b'}}]}",
                        or(condition("role", eq("a")), condition("role", eq("b")))),
                where("and alone",
                        "{'$and':[{'active':{'$eq':true}},{'age':{'$gte':18}}]}",
                        and(condition("active", eq(true)), condition("age", gte(18)))),
                where("plain conditions, then or",
                        "{'$and':[{'active':{'$eq':true},'age':{'$gte':18}},{'$or':[{'role':{'$eq':'a'}}]}]}",
                        condition("active", eq(true)), condition("age", gte(18)), or(condition("role", eq("a")))),
                where("or, then a plain condition",
                        "{'$and':[{'$or':[{'role':{'$eq':'a'}}]},{'active':{'$eq':true}}]}",
                        or(condition("role", eq("a"))), condition("active", eq(true))),
                where("two or groups",
                        "{'$and':[{'$or':[{'role':{'$eq':'a'}}]},{'$or':[{'age':{'$gte':18}}]}]}",
                        or(condition("role", eq("a"))), or(condition("age", gte(18)))),
                where("two conditions on one field",
                        "{'$and':[{'age':{'$gte':18}},{'age':{'$lt':65}}]}",
                        condition("age", gte(18)), condition("age", lt(65))),
                where("and groups are extended, not nested",
                        "{'$and':[{'active':{'$eq':true}},{'age':{'$gte':18}},{'age':{'$lt':65}},{'role':{'$eq':'a'}}]}",
                        condition("active", eq(true)), and(condition("age", gte(18)), condition("age", lt(65))),
                        condition("role", eq("a"))));
    }

    private static Arguments where(String name, String expected, JsonNode... conditions) {
        return Arguments.of(Named.of(name, conditions), expected.replace('\'', '"'));
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirWhere")
    void whereShouldKeepEveryCondition(JsonNode[] conditions, String expected) throws Exception {
        QueryBuilder builder = new QueryBuilder("User", paths, null, mapper, parser);

        builder.where(conditions);

        assertEquals(mapper.readTree("{\"$from\":\"User\",\"$where\":" + expected + "}"), builder.build());
    }

    @ParameterizedTest
    @MethodSource("conditionsAndTheirWhere")
    void whereShouldAddToTheConditionsOfEarlierCalls(JsonNode[] conditions, String expected) throws Exception {
        QueryBuilder builder = new QueryBuilder("User", paths, null, mapper, parser);

        for (JsonNode condition : conditions) {
            builder.where(condition);
        }

        assertEquals(mapper.readTree("{\"$from\":\"User\",\"$where\":" + expected + "}"), builder.build());
    }

    /// Applications keep conditions in constants and use them in many queries.
    @Test
    void whereShouldNotChangeTheConditionsItIsGiven() {
        JsonNode shared = and(condition("active", eq(true)));
        JsonNode before = shared.deepCopy();

        new QueryBuilder("User", paths, null, mapper, parser)
                .where(shared).where(condition("age", gte(18))).where(condition("age", lt(65)));

        assertEquals(before, shared);
    }

    @Test
    void orderByShouldSetSortDirection() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedBody.set(request.body());
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[]}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.orderByAsc("name").orderByDesc("createdAt").execute();

        assertTrue(capturedBody.get().contains("\"ASC\""));
        assertTrue(capturedBody.get().contains("\"DESC\""));
    }

    @Test
    void paginationShouldSetIndexAndSize() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedBody.set(request.body());
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[]}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.pageNo(2).pageSize(25).execute();

        assertTrue(capturedBody.get().contains("\"$index\""));
        assertTrue(capturedBody.get().contains("25"));
    }

    @Test
    void selectShouldAddFieldsToBody() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedBody.set(request.body());
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[]}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.select("id", "name").execute();

        assertTrue(capturedBody.get().contains("\"$select\""));
        assertTrue(capturedBody.get().contains("\"id\""));
        assertTrue(capturedBody.get().contains("\"name\""));
    }

    @Test
    void expandShouldAddRelationsToBody() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        RequestSender sender = request -> {
            capturedBody.set(request.body());
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[]}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.expand("profile", "permissions").execute();

        assertTrue(capturedBody.get().contains("\"$expand\""));
        assertTrue(capturedBody.get().contains("\"profile\""));
    }

    @Test
    void countShouldReturnLong() {
        List<SpeedyRequest> sent = new ArrayList<>();
        RequestSender sender = request -> {
            sent.add(request);
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"count\":15}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser)
                .where(condition("active", eq(true))).select("name").expand("Role").orderByAsc("name").pageSize(5);
        JsonNode before = builder.build();
        long count = builder.count();

        assertEquals(15, count);
        assertEquals("POST " + paths.queryPath("User"), sent.get(0).method() + " " + sent.get(0).url());
        assertEquals("{\"$from\":\"User\",\"$where\":{\"active\":{\"$eq\":true}},\"$select\":[\"$count\"]}", sent.get(0).body());
        assertEquals(before, builder.build(), "counting must not change what execute() sends later");
    }

    @Test
    void executeShouldReturnResult() {
        RequestSender sender = request -> new SpeedyRawResponse(200, Collections.emptyMap(),
                "{\"payload\":[{\"name\":\"Alice\"}],\"pageIndex\":0,\"pageSize\":10}");

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        SpeedyResult result = builder.execute();
        assertNotNull(result);
    }

    @Test
    void buildShouldNotSendRequest() {
        AtomicReference<Boolean> sent = new AtomicReference<>(false);
        RequestSender sender = request -> {
            sent.set(true);
            return new SpeedyRawResponse(200, Collections.emptyMap(), "{\"payload\":[]}");
        };

        QueryBuilder builder = new QueryBuilder("User", paths, sender, mapper, parser);
        builder.where(condition("active", eq(true))).build();
        assertFalse(sent.get());
    }
}

package com.github.silent.samurai.speedy.client.builder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.client.SpeedyAggregateResult;
import com.github.silent.samurai.speedy.client.format.JsonFormat;
import com.github.silent.samurai.speedy.client.internal.PathBuilder;
import com.github.silent.samurai.speedy.client.internal.ResponseParser;
import com.github.silent.samurai.speedy.client.transport.SpeedyRawResponse;
import com.github.silent.samurai.speedy.client.transport.SpeedyRequest;
import com.github.silent.samurai.speedy.enums.DateUnit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.condition;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.eq;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.gt;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.gte;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.lt;
import static com.github.silent.samurai.speedy.client.SpeedyQuery.or;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AggregateBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<SpeedyRequest> sent = new AtomicReference<>();

    private AggregateBuilder builder(String response) {
        return new AggregateBuilder("Order", new PathBuilder("http://localhost", "/speedy/v1/"), request -> {
            sent.set(request);
            return new SpeedyRawResponse(200, Collections.emptyMap(), response);
        }, mapper, new ResponseParser(mapper), new JsonFormat(mapper));
    }

    @Test
    void sendsEveryClause() throws Exception {
        builder("{\"payload\":[]}")
                .where(condition("status", eq("PAID")))
                .groupBy("category.name").groupBy("createdAt", DateUnit.MONTH)
                .count("orders").count("noted", "note").countDistinct("buyers", "customer")
                .sum("total", "amount").avg("average", "amount").min("least", "amount").max("most", "amount")
                .having(condition("total", gt(1000)))
                .orderByDesc("total").orderByAsc("createdAt")
                .pageNo(1).pageSize(50)
                .execute();

        assertEquals("POST", sent.get().method());
        assertEquals("http://localhost/speedy/v1/Order/$aggregate", sent.get().url());
        assertEquals(mapper.readTree("""
                {"$from":"Order","$where":{"status":{"$eq":"PAID"}},
                 "$groupBy":[{"field":"category.name"},{"field":"createdAt","unit":"month"}],
                 "$aggregate":{"orders":{"function":"count"},"noted":{"function":"count","field":"note"},
                   "buyers":{"function":"countDistinct","field":"customer"},"total":{"function":"sum","field":"amount"},
                   "average":{"function":"avg","field":"amount"},"least":{"function":"min","field":"amount"},
                   "most":{"function":"max","field":"amount"}},
                 "$having":{"total":{"$gt":1000}},"$orderBy":{"total":"desc","createdAt":"asc"},
                 "$page":{"$index":1,"$size":50}}"""), mapper.readTree(sent.get().body()));
    }

    /// Two conditions on one field, and one that is an {@code $or}: neither may replace the other. They
    /// stay on one level, because the server limits the nesting.
    @Test
    void severalConditionsMustAllHold() throws Exception {
        assertEquals(mapper.readTree("""
                        {"$and":[{"at":{"$gte":1}},{"at":{"$lt":5}},{"$or":[{"a":{"$eq":1}},{"b":{"$eq":2}}]}]}"""),
                mapper.readTree(builder("").where(condition("at", gte(1)), condition("at", lt(5)))
                        .where(or(condition("a", eq(1)), condition("b", eq(2)))).build().get("$where").toString()));
        assertEquals(mapper.readTree("""
                        {"$and":[{"n":{"$gt":1}},{"n":{"$lt":5}},{"total":{"$gt":9}}]}"""),
                mapper.readTree(builder("").having(condition("n", gt(1)), condition("n", lt(5)), condition("total", gt(9)))
                        .build().get("$having").toString()));
        assertThrows(IllegalArgumentException.class, () -> builder("").where(mapper.createObjectNode()));
    }

    @Test
    void keepsEveryDigit() {
        SpeedyAggregateResult result = builder("""
                {"payload":[{"group":{"category":{"name":"Food"},"note":null},"totals":{"total":12345678901234567.89,"least":null}}],
                 "pageIndex":1,"pageSize":1,"totalCount":21,"totalPages":2}""").sum("total", "amount").execute();

        SpeedyAggregateResult.Row row = result.rows().get(0);
        assertEquals(new BigDecimal("12345678901234567.89"), row.total("total"));
        assertNull(row.total("least"));
        assertThrows(IllegalArgumentException.class, () -> row.total("other"));
        assertEquals("Food", row.group("category.name").asText());
        assertTrue(row.group("note").isNull());
        assertTrue(row.group("other").isMissingNode());
        assertEquals("Food", row.group(Order.class).category.name);
        assertEquals(21, result.totalCount());
        assertEquals(2, result.totalPages());
        assertEquals(1, result.pageIndex());
    }

    static class Order {
        public Category category;
        public String note;
    }

    static class Category {
        public String name;
    }
}

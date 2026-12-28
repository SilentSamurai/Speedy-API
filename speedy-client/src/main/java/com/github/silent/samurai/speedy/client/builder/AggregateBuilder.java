package com.github.silent.samurai.speedy.client.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.client.SpeedyAggregateResult;
import com.github.silent.samurai.speedy.client.exception.SpeedyConnectionException;
import com.github.silent.samurai.speedy.client.exception.SpeedyException;
import com.github.silent.samurai.speedy.client.format.SpeedyFormat;
import com.github.silent.samurai.speedy.client.internal.FormatHeaders;
import com.github.silent.samurai.speedy.client.internal.PathBuilder;
import com.github.silent.samurai.speedy.client.internal.RequestSender;
import com.github.silent.samurai.speedy.client.internal.ResponseParser;
import com.github.silent.samurai.speedy.client.transport.SpeedyRequest;
import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.DateUnit;

import java.io.IOException;

/**
 * Fluent builder for numbers calculated over groups of rows ({@code $aggregate}).
 *
 * <pre>{@code
 * import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
 *
 * SpeedyAggregateResult sales = speedy.aggregate("Order")
 *     .where(condition("createdAt", gte("2026-01-01T00:00:00")))
 *     .groupBy("status")
 *     .groupBy("createdAt", DateUnit.MONTH)
 *     .sum("total", "amount")
 *     .count("orders")
 *     .having(condition("total", gt(1000)))
 *     .orderByAsc("createdAt")
 *     .execute();
 *
 * for (SpeedyAggregateResult.Row row : sales.rows()) {
 *     String status = row.group("status").asText();
 *     BigDecimal total = row.total("total");
 * }
 * }</pre>
 */
public class AggregateBuilder {

    private final String entity;
    private final ObjectNode body;
    private final PathBuilder paths;
    private final RequestSender sender;
    private final ResponseParser parser;
    private final SpeedyFormat format;

    public AggregateBuilder(String entity, PathBuilder paths, RequestSender sender,
                            ObjectMapper mapper, ResponseParser parser, SpeedyFormat format) {
        this.entity = entity;
        this.paths = paths;
        this.sender = sender;
        this.parser = parser;
        this.format = format;
        this.body = mapper.createObjectNode();
        this.body.put("$from", entity);
    }

    /**
     * Limits the rows to look at. Several conditions, also from several calls, must all hold.
     */
    public AggregateBuilder where(JsonNode... conditions) {
        addConditions("$where", conditions);
        return this;
    }

    /**
     * Groups by the value of a field, which may belong to a linked entity ({@code "category.name"}).
     */
    public AggregateBuilder groupBy(String field) {
        return groupBy(field, null);
    }

    /**
     * Groups by the period a date lies in. The result has the first moment of the period.
     */
    public AggregateBuilder groupBy(String field, DateUnit unit) {
        ObjectNode group = body.withArray("$groupBy").addObject().put("field", field);
        if (unit != null) {
            group.put("unit", unit.wireName());
        }
        return this;
    }

    /**
     * Counts the rows of each group.
     */
    public AggregateBuilder count(String name) {
        return aggregate(name, AggregateFunction.COUNT, null);
    }

    /**
     * Counts the rows of each group that have a value in {@code field}.
     */
    public AggregateBuilder count(String name, String field) {
        return aggregate(name, AggregateFunction.COUNT, field);
    }

    public AggregateBuilder countDistinct(String name, String field) {
        return aggregate(name, AggregateFunction.COUNT_DISTINCT, field);
    }

    public AggregateBuilder sum(String name, String field) {
        return aggregate(name, AggregateFunction.SUM, field);
    }

    public AggregateBuilder avg(String name, String field) {
        return aggregate(name, AggregateFunction.AVG, field);
    }

    public AggregateBuilder min(String name, String field) {
        return aggregate(name, AggregateFunction.MIN, field);
    }

    public AggregateBuilder max(String name, String field) {
        return aggregate(name, AggregateFunction.MAX, field);
    }

    private AggregateBuilder aggregate(String name, AggregateFunction function, String field) {
        ObjectNode aggregate = body.withObject("/$aggregate").putObject(name).put("function", function.wireName());
        if (field != null) {
            aggregate.put("field", field);
        }
        return this;
    }

    /**
     * Limits the groups to return, by the names given to the numbers. Several conditions must all hold.
     */
    public AggregateBuilder having(JsonNode... conditions) {
        addConditions("$having", conditions);
        return this;
    }

    /**
     * Sorts by a field that is grouped by, or by the name of a number.
     */
    public AggregateBuilder orderByAsc(String name) {
        body.withObject("/$orderBy").put(name, "asc");
        return this;
    }

    /**
     * Sorts by a field that is grouped by, or by the name of a number, the largest first.
     */
    public AggregateBuilder orderByDesc(String name) {
        body.withObject("/$orderBy").put(name, "desc");
        return this;
    }

    /**
     * Sets the page number (0-based).
     */
    public AggregateBuilder pageNo(int pageNo) {
        body.withObject("/$page").put("$index", pageNo);
        return this;
    }

    /**
     * Sets the number of groups per page. Without it, the server's default applies, which may be fewer
     * than a chart needs; see {@link SpeedyAggregateResult#totalCount()}.
     */
    public AggregateBuilder pageSize(int pageSize) {
        body.withObject("/$page").put("$size", pageSize);
        return this;
    }

    /**
     * Builds the request body without executing.
     */
    public JsonNode build() {
        return body.deepCopy();
    }

    /**
     * Executes the request and returns the groups.
     *
     * @throws SpeedyException           on HTTP errors
     * @throws SpeedyConnectionException on network failures
     */
    public SpeedyAggregateResult execute() {
        SpeedyRequest request = new SpeedyRequest("POST", paths.aggregatePath(entity),
                FormatHeaders.forBody(format), format.write(body));
        try {
            return parser.parseAggregateResponse(sender.send(request));
        } catch (IOException e) {
            throw new SpeedyConnectionException("Aggregate request failed: " + e.getMessage(), e);
        }
    }

    /**
     * A single condition is sent as it is. As soon as there are more, they become the entries of an
     * {@code $and}: two of them may be about the same field.
     */
    private void addConditions(String clause, JsonNode... conditions) {
        for (JsonNode condition : conditions) {
            if (condition == null || !condition.isObject() || condition.isEmpty()) {
                throw new IllegalArgumentException("A condition must not be null or empty.");
            }
            JsonNode present = body.get(clause);
            if (present == null) {
                body.set(clause, condition);
            } else {
                ObjectNode both = body.objectNode();
                both.putArray("$and").add(present).add(condition);
                body.set(clause, both);
            }
        }
    }
}

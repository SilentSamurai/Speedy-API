package com.github.silent.samurai.speedy.client.builder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.client.SpeedyResult;
import com.github.silent.samurai.speedy.client.exception.SpeedyConnectionException;
import com.github.silent.samurai.speedy.client.format.JsonFormat;
import com.github.silent.samurai.speedy.client.format.SpeedyFormat;
import com.github.silent.samurai.speedy.client.internal.FormatHeaders;
import com.github.silent.samurai.speedy.client.internal.PathBuilder;
import com.github.silent.samurai.speedy.client.internal.RequestSender;
import com.github.silent.samurai.speedy.client.internal.ResponseParser;
import com.github.silent.samurai.speedy.client.internal.WhereClause;
import com.github.silent.samurai.speedy.client.transport.SpeedyRawResponse;
import com.github.silent.samurai.speedy.client.transport.SpeedyRequest;

import java.io.IOException;

/**
 * Fluent builder for executing advanced queries against the Speedy API.
 *
 * <pre>{@code
 * import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
 *
 * List<User> users = speedy.query("User")
 *     .where(condition("active", eq(true)))
 *     .orderByAsc("name")
 *     .pageSize(20)
 *     .execute()
 *     .list(User.class);
 *
 * long count = speedy.query("User")
 *     .where(condition("active", eq(true)))
 *     .count();
 * }</pre>
 */
public class QueryBuilder {

    private final String entity;
    private final ObjectNode body;
    private final PathBuilder paths;
    private final RequestSender sender;
    private final ObjectMapper mapper;
    private final ResponseParser parser;
    private final SpeedyFormat format;

    public QueryBuilder(String entity, PathBuilder paths, RequestSender sender,
                        ObjectMapper mapper, ResponseParser parser) {
        this(entity, paths, sender, mapper, parser, new JsonFormat(mapper));
    }

    public QueryBuilder(String entity, PathBuilder paths, RequestSender sender,
                        ObjectMapper mapper, ResponseParser parser, SpeedyFormat format) {
        this.entity = entity;
        this.paths = paths;
        this.sender = sender;
        this.mapper = mapper;
        this.parser = parser;
        this.format = format;
        this.body = mapper.createObjectNode();
        this.body.put("$from", entity);
    }

    /**
     * Adds WHERE conditions to the query. A row must match all of them, including those of earlier
     * calls.
     */
    public QueryBuilder where(JsonNode... conditions) {
        if (conditions == null) {
            return this;
        }
        for (JsonNode condition : conditions) {
            if (!body.has("$where")) {
                body.set("$where", mapper.createObjectNode());
            }
            WhereClause.add((ObjectNode) body.get("$where"), condition);
        }
        return this;
    }

    /**
     * Sets ascending order for the given field.
     */
    public QueryBuilder orderByAsc(String field) {
        if (!body.has("$orderBy")) {
            body.set("$orderBy", mapper.createObjectNode());
        }
        ((ObjectNode) body.get("$orderBy")).put(field, "ASC");
        return this;
    }

    /**
     * Sets descending order for the given field.
     */
    public QueryBuilder orderByDesc(String field) {
        if (!body.has("$orderBy")) {
            body.set("$orderBy", mapper.createObjectNode());
        }
        ((ObjectNode) body.get("$orderBy")).put(field, "DESC");
        return this;
    }

    /**
     * Sets the page number (0-based).
     */
    public QueryBuilder pageNo(int pageNo) {
        ObjectNode pageNode;
        if (!body.has("$page")) {
            pageNode = mapper.createObjectNode();
            body.set("$page", pageNode);
        } else {
            pageNode = (ObjectNode) body.get("$page");
        }
        pageNode.put("$index", pageNo);
        return this;
    }

    /**
     * Sets the page size (number of items per page).
     */
    public QueryBuilder pageSize(int pageSize) {
        ObjectNode pageNode;
        if (!body.has("$page")) {
            pageNode = mapper.createObjectNode();
            body.set("$page", pageNode);
        } else {
            pageNode = (ObjectNode) body.get("$page");
        }
        pageNode.put("$size", pageSize);
        return this;
    }

    /**
     * Specifies which fields to include in the response (projection).
     */
    public QueryBuilder select(String... fields) {
        ArrayNode selectArray;
        if (!body.has("$select")) {
            selectArray = mapper.createArrayNode();
            body.set("$select", selectArray);
        } else {
            selectArray = (ArrayNode) body.get("$select");
        }
        for (String field : fields) {
            selectArray.add(field);
        }
        return this;
    }

    /**
     * Specifies which related entities to expand/include in the response.
     */
    public QueryBuilder expand(String... relations) {
        ArrayNode expandArray;
        if (!body.has("$expand")) {
            expandArray = mapper.createArrayNode();
            body.set("$expand", expandArray);
        } else {
            expandArray = (ArrayNode) body.get("$expand");
        }
        for (String relation : relations) {
            expandArray.add(relation);
        }
        return this;
    }

    /**
     * Builds the JSON query body without executing.
     */
    public JsonNode build() {
        return body.deepCopy();
    }

    /**
     * Executes the query and returns entity results.
     *
     * @return SpeedyResult containing the matched entities
     * @throws SpeedyException           on HTTP errors
     * @throws SpeedyConnectionException on network failures
     */
    public SpeedyResult execute() {
        String url = paths.queryPath(entity);
        String requestBody = format.write(body);
        SpeedyRequest request = new SpeedyRequest("POST", url, FormatHeaders.forBody(format), requestBody);
        try {
            SpeedyRawResponse response = sender.send(request);
            return parser.parseEntityResponse(response);
        } catch (IOException e) {
            throw new SpeedyConnectionException("Query request failed: " + e.getMessage(), e);
        }
    }

    /**
     * Counts the entities that match the conditions. Everything else, such as the page or the selected
     * fields, does not matter here and stays as it is for a later {@link #execute()}.
     *
     * @return the number of matching entities
     * @throws SpeedyException           on HTTP errors
     * @throws SpeedyConnectionException on network failures
     */
    public long count() {
        String url = paths.queryPath(entity);
        ObjectNode countBody = mapper.createObjectNode();
        countBody.put("$from", entity);
        if (body.has("$where")) {
            countBody.set("$where", body.get("$where"));
        }
        countBody.putArray("$select").add("$count");
        String requestBody = format.write(countBody);
        SpeedyRequest request = new SpeedyRequest("POST", url, FormatHeaders.forBody(format), requestBody);
        try {
            SpeedyRawResponse response = sender.send(request);
            return parser.parseCountResponse(response);
        } catch (IOException e) {
            throw new SpeedyConnectionException("Count request failed: " + e.getMessage(), e);
        }
    }
}

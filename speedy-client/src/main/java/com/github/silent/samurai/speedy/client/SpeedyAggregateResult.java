package com.github.silent.samurai.speedy.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The groups of an {@code $aggregate} request.
 */
public class SpeedyAggregateResult {

    private final List<Row> rows;
    private final int pageIndex;
    private final long totalCount;
    private final int totalPages;

    public SpeedyAggregateResult(JsonNode payload, int pageIndex, long totalCount, int totalPages, ObjectMapper mapper) {
        List<Row> groups = new ArrayList<>();
        payload.forEach(row -> groups.add(new Row(row.path("group"), row.path("totals"), mapper)));
        this.rows = Collections.unmodifiableList(groups);
        this.pageIndex = pageIndex;
        this.totalCount = totalCount;
        this.totalPages = totalPages;
    }

    /**
     * The groups on this page.
     */
    public List<Row> rows() {
        return rows;
    }

    public int pageIndex() {
        return pageIndex;
    }

    /**
     * The number of groups on all pages. If it is larger than the number of {@link #rows()}, the page
     * does not have them all.
     */
    public long totalCount() {
        return totalCount;
    }

    public int totalPages() {
        return totalPages;
    }

    /**
     * One group.
     */
    public static class Row {

        private final JsonNode group;
        private final JsonNode totals;
        private final ObjectMapper mapper;

        Row(JsonNode group, JsonNode totals, ObjectMapper mapper) {
            this.group = group;
            this.totals = totals;
            this.mapper = mapper;
        }

        /**
         * The value of a field that was grouped by, by the path used in {@code groupBy}. A missing node
         * if it was not grouped by.
         */
        public JsonNode group(String field) {
            JsonNode value = group;
            for (String part : field.split("\\.")) {
                value = value.path(part);
            }
            return value;
        }

        /**
         * The fields that were grouped by as an object of the entity. All its other fields are empty.
         */
        public <T> T group(Class<T> type) {
            try {
                return mapper.treeToValue(group.isObject() ? group : mapper.createObjectNode(), type);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Failed to deserialize group", e);
            }
        }

        /**
         * The number with the given name, or {@code null} if there was nothing to calculate it from, such
         * as the sum of a field that is empty in all rows of the group.
         *
         * @throws IllegalArgumentException if no number has that name
         */
        public BigDecimal total(String name) {
            JsonNode value = totals.path(name);
            if (value instanceof MissingNode) {
                throw new IllegalArgumentException("No number is called '" + name + "'.");
            }
            // XML has texts only.
            return value.isNull() ? null : value.isTextual() ? new BigDecimal(value.asText()) : value.decimalValue();
        }
    }
}

package com.github.silent.samurai.speedy.client.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Map;

/**
 * Collects the conditions of a query in its {@code $where} object, or those on groups in {@code $having}.
 *
 * <p>The server ignores conditions outside these objects. Inside them, {@code $and} and {@code $or}
 * must be the only key of their object, and a field can have only one operator.
 */
public final class WhereClause {

    private WhereClause() {
    }

    /**
     * Adds a condition to {@code where}, so that a row must match it and everything added before.
     * Fields share one object where possible; otherwise the conditions are combined with {@code $and}.
     */
    public static void add(ObjectNode where, JsonNode condition) {
        if (condition.isEmpty()) {
            return;
        }
        ObjectNode added = (ObjectNode) condition;
        if (where.isEmpty() || canShareObject(where, added)) {
            where.setAll(added);
            return;
        }
        ArrayNode all = where.arrayNode();
        addParts(all, where.deepCopy());
        addParts(all, added);
        where.removeAll();
        where.set("$and", all);
    }

    private static boolean canShareObject(ObjectNode where, ObjectNode condition) {
        if (isGroup(where) || isGroup(condition)) {
            return false;
        }
        for (Map.Entry<String, JsonNode> field : condition.properties()) {
            if (where.has(field.getKey())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isGroup(ObjectNode condition) {
        return condition.has("$and") || condition.has("$or");
    }

    /** Takes an {@code $and} apart instead of nesting it, because the server limits the nesting. */
    private static void addParts(ArrayNode all, ObjectNode condition) {
        if (condition.size() == 1 && condition.get("$and") instanceof ArrayNode parts) {
            all.addAll(parts);
        } else {
            all.add(condition);
        }
    }
}

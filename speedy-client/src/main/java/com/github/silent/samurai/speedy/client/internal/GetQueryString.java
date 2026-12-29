package com.github.silent.samurai.speedy.client.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the query string of a GET request. The result is percent-encoded and goes into the URL
 * as it is.
 */
public final class GetQueryString {

    private GetQueryString() {
    }

    /**
     * @param keys     filter fields and their values; nested objects become dotted paths
     * @param select   fields to return, or empty for all
     * @param pageSize items per page, or {@code null} for the server's default
     * @param pageNo   zero-based page number, or {@code null} for the first page
     * @param expand   relations to expand, or empty for none
     * @return the query string without a leading {@code ?}, empty if nothing was asked for
     */
    public static String of(ObjectNode keys, List<String> select, Integer pageSize, Integer pageNo,
                            List<String> expand) {
        List<String> parameters = new ArrayList<>();
        addKeys(parameters, "", keys);
        if (!select.isEmpty()) {
            parameters.add("$select=" + encodeList(select));
        }
        if (pageSize != null) {
            parameters.add("$pageSize=" + pageSize);
        }
        if (pageNo != null) {
            parameters.add("$pageNo=" + pageNo);
        }
        if (!expand.isEmpty()) {
            parameters.add("$expand=" + encodeList(expand));
        }
        return String.join("&", parameters);
    }

    private static void addKeys(List<String> parameters, String parentPath, ObjectNode keys) {
        for (Map.Entry<String, JsonNode> key : keys.properties()) {
            String path = parentPath + key.getKey();
            if (key.getValue() instanceof ObjectNode nested) {
                addKeys(parameters, path + ".", nested);
            } else {
                parameters.add(encode(path) + "=" + encode(asLiteral(JsonValues.textOf(key.getValue()))));
            }
        }
    }

    /**
     * Quotes text that the server would otherwise read as syntax rather than as the value: a
     * leading {@code $} refers to another field, enclosing quotes and outer whitespace are removed,
     * and an empty value counts as missing. One pair of quotes is all the server strips, so whatever
     * is inside arrives unchanged.
     */
    private static String asLiteral(String text) {
        boolean readAsSyntax = text.isBlank()
                || text.startsWith("$")
                || text.startsWith("'")
                || text.startsWith("\"")
                || !text.equals(text.strip());
        return readAsSyntax ? "'" + text + "'" : text;
    }

    private static String encodeList(List<String> names) {
        return names.stream().map(GetQueryString::encode).collect(Collectors.joining(","));
    }

    /** Percent-encodes everything outside the unreserved characters, spaces included. */
    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}

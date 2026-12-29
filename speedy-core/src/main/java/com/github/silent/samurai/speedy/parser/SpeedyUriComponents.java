package com.github.silent.samurai.speedy.parser;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The query parameters of a URI, as used by Speedy's URL query language. {@link ResourcePath} reads the path.
 *
 * <p>This intentionally accepts the relaxed URI forms supported by Speedy, including quoted
 * values and spaces, which {@link java.net.URI} rejects unless they are pre-encoded.</p>
 */
public final class SpeedyUriComponents {

    private final Map<String, List<String>> queryParameters;

    private SpeedyUriComponents(Map<String, List<String>> queryParameters) {
        Map<String, List<String>> immutableParameters = new LinkedHashMap<>();
        queryParameters.forEach((key, values) -> immutableParameters.put(key, Collections.unmodifiableList(values)));
        this.queryParameters = Collections.unmodifiableMap(immutableParameters);
    }

    /**
     * Splits the query of a raw request URI into parameters, then decodes each part.
     *
     * <p>In that order: an encoded {@code &} or {@code =} is part of the value it was
     * encoded in, and decoding first would turn it into a delimiter. The input must therefore still
     * be percent-encoded, and is decoded exactly once.</p>
     *
     * <p>Whitespace around a parameter name is dropped, because the relaxed form allows
     * {@code $pageSize = 10 & $pageNo = 2}. Values are returned as written.</p>
     */
    public static SpeedyUriComponents parse(String uri) {
        int queryStart = uri.indexOf('?');
        String query = queryStart >= 0 ? uri.substring(queryStart + 1) : "";

        Map<String, List<String>> parameters = new LinkedHashMap<>();
        for (String parameter : query.split("&")) {
            if (parameter.isEmpty()) {
                continue;
            }
            int equals = parameter.indexOf('=');
            String name = decode(equals >= 0 ? parameter.substring(0, equals) : parameter).strip();
            String value = equals >= 0 ? decode(parameter.substring(equals + 1)) : null;
            parameters.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
        }

        return new SpeedyUriComponents(parameters);
    }

    private static String decode(String encoded) {
        return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }

    public Map<String, List<String>> getQueryParameters() {
        return queryParameters;
    }

    public String getFirstQueryParameter(String name) {
        List<String> values = queryParameters.get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}

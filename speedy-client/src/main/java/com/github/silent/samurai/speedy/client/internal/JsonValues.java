package com.github.silent.samurai.speedy.client.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.POJONode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Turns Java values into the JSON values the server reads. Dates and times become ISO text, whatever
 * the wire format of the request and the {@link ObjectMapper} of the client.
 */
public final class JsonValues {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private JsonValues() {
    }

    /** Converts any value; {@code null} becomes a JSON null. */
    public static JsonNode of(Object value) {
        return MAPPER.valueToTree(value);
    }

    /** The text of a value that is no object or array, for formats that have only text. */
    public static String textOf(JsonNode value) {
        return unwrap(value).asText();
    }

    /** Converts a Java object that Jackson only holds on to, such as an enum set as field of a builder. */
    public static JsonNode unwrap(JsonNode value) {
        return value instanceof POJONode holder ? of(holder.getPojo()) : value;
    }
}

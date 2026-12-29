package com.github.silent.samurai.speedy.client.format;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.silent.samurai.speedy.client.exception.SpeedyDeserializationException;

/**
 * YAML wire format, matching the server's {@code speedy-yaml-io} provider
 * ({@code application/yaml}).
 *
 * <p>Requires {@code com.fasterxml.jackson.dataformat:jackson-dataformat-yaml}
 * on the classpath (declared {@code <optional>} by this module — add it to your
 * own build to use this format).
 *
 * <p>YAML's Jackson backend shares the JSON tree model, so request trees
 * serialize directly and response bodies parse straight into the standard
 * envelope shape.
 */
public final class YamlFormat implements SpeedyFormat {

    public static final String CONTENT_TYPE = "application/yaml;charset=UTF-8";

    private final ObjectMapper yamlMapper = new YAMLMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Override
    public String contentType() {
        return CONTENT_TYPE;
    }

    @Override
    public String write(JsonNode tree) {
        try {
            return yamlMapper.writeValueAsString(tree);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize request body", e);
        }
    }

    @Override
    public JsonNode read(String body) {
        try {
            return yamlMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new SpeedyDeserializationException("Failed to parse YAML response: " + e.getMessage(), e);
        }
    }

    @Override
    public JsonNode readAggregates(String body) {
        try {
            return yamlMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
        } catch (JsonProcessingException e) {
            throw new SpeedyDeserializationException("Failed to parse YAML response: " + e.getMessage(), e);
        }
    }
}

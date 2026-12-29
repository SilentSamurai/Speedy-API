package com.github.silent.samurai.speedy.client.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FieldUtilTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void simpleFieldShouldBeSetDirectly() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "name", "Alice");
        assertEquals("Alice", root.get("name").asText());
    }

    @Test
    void dotNotationShouldCreateNestedObjects() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "address.city", "Seattle");
        assertTrue(root.has("address"));
        assertTrue(root.get("address").isObject());
        assertEquals("Seattle", root.get("address").get("city").asText());
    }

    @Test
    void deepNestingShouldCreateIntermediateNodes() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "a.b.c.d", "deep");
        assertEquals("deep", root.get("a").get("b").get("c").get("d").asText());
    }

    @Test
    void overwriteExistingShouldPreservePeerFields() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "address.city", "Seattle");
        FieldUtil.setField(root, "address.zip", "98101");
        assertEquals("Seattle", root.get("address").get("city").asText());
        assertEquals("98101", root.get("address").get("zip").asText());
    }

    @Test
    void intValueShouldBeSetCorrectly() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "age", 25);
        assertEquals(25, root.get("age").asInt());
    }

    @Test
    void booleanValueShouldBeSetCorrectly() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "active", true);
        assertTrue(root.get("active").asBoolean());
    }

    @Test
    void datesShouldBecomeIsoText() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "day", LocalDate.of(2026, 2, 3));
        FieldUtil.setField(root, "at", Instant.parse("2026-02-03T04:05:06Z"));
        FieldUtil.setField(root, "zoned", ZonedDateTime.of(2026, 2, 3, 4, 5, 6, 0, ZoneId.of("Europe/Paris")));
        assertEquals("{\"day\":\"2026-02-03\",\"at\":\"2026-02-03T04:05:06Z\",\"zoned\":\"2026-02-03T04:05:06+01:00\"}",
                root.toString());
    }

    @Test
    void nullValueShouldSetNullNode() {
        ObjectNode root = mapper.createObjectNode();
        FieldUtil.setField(root, "optional", null);
        assertTrue(root.get("optional").isNull());
    }
}

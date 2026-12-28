package com.github.silent.samurai.speedy.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeedyQueryTest {

    /// The server has no {@code $contains}; the search is a {@code $matches} pattern open at both ends.
    @ParameterizedTest
    @CsvSource({"urgent,*urgent*", "50% off,*50% off*", "a_b\\c,*a_b\\c*", "$name,*$name*"})
    void containsSearchesForTheTextAnywhere(String text, String pattern) {
        assertEquals("{\"$matches\":" + JsonNodeFactory.instance.textNode(pattern) + "}", contains(text).toString());
    }

    @Test
    void containsAcceptsWhateverJacksonWritesAsText() {
        assertEquals("*WARM*", contains(Tone.WARM).path("$matches").asText());
        assertEquals("*x*", contains('x').path("$matches").asText());
        assertEquals("*node*", contains(JsonNodeFactory.instance.textNode("node")).path("$matches").asText());
    }

    /// {@code $matches} cannot express a literal {@code *} or {@code ?}. Passing them through would
    /// quietly return rows that do not contain the text.
    @ParameterizedTest
    @ValueSource(strings = {"5*", "really?"})
    void containsRefusesTextItCannotSearchForLiterally(String text) {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> contains(text));

        assertTrue(thrown.getMessage().contains("matches("), thrown.getMessage());
    }

    @ParameterizedTest
    @MethodSource("notText")
    void containsRefusesAnythingButText(Object value) {
        assertThrows(IllegalArgumentException.class, () -> contains(value));
    }

    static Stream<Object> notText() {
        return Stream.of(null, 5, true, List.of("a"));
    }

    @Test
    void whereMergesPlainConditionsOnDifferentFields() throws Exception {
        assertWhere("{'active':{'$eq':true},'age':{'$gte':18}}",
                from("User").where(condition("active", eq(true)), condition("age", gte(18))));
    }

    @Test
    void whereKeepsTheConditionsAroundAGroup() throws Exception {
        assertWhere("{'$and':[{'active':{'$eq':true}},{'$or':[{'role':{'$eq':'a'}}]},{'age':{'$gte':18}}]}",
                from("User").where(condition("active", eq(true)), or(condition("role", eq("a"))),
                        condition("age", gte(18))));
    }

    @Test
    void whereKeepsBothConditionsOnOneField() throws Exception {
        assertWhere("{'$and':[{'age':{'$gte':18}},{'age':{'$lt':65}}]}",
                from("User").where(condition("age", gte(18)), condition("age", lt(65))));
    }

    @Test
    void whereKeepsEveryFieldOfACondition() throws Exception {
        assertWhere("{'active':true,'age':18}",
                from("User").where(new ObjectMapper().createObjectNode().put("active", true).put("age", 18)));
    }

    @Test
    void anotherWhereReplacesTheEarlierOne() throws Exception {
        assertWhere("{'age':{'$gte':18}}",
                from("User").where(or(condition("role", eq("a")))).where(condition("age", gte(18))));
    }

    private static void assertWhere(String expected, SpeedyQuery query) throws Exception {
        JsonNode where = query.build().get("$where");
        assertEquals(new ObjectMapper().readTree(expected.replace('\'', '"')), where);
    }

    private enum Tone {WARM}
}

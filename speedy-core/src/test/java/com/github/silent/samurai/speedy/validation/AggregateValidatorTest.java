package com.github.silent.samurai.speedy.validation;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.serialization.MapStructureReader;
import com.github.silent.samurai.speedy.serialization.StructureToAggregate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// What a field may be used for, and the limits. Which requests are understood at all is tested over HTTP.
class AggregateValidatorTest {

    private static final Map<String, Object> COUNT = Map.of("function", "count");

    private final AggregateValidator validator = new AggregateValidator(new DefaultQueryValidator(3, 4, 5), 3, 4);

    @Test
    void aFieldThatNoResponseShowsCannotBeUsed() {
        for (String field : List.of("hidden", "secret", "category.hidden")) {
            assertRefused("Field '" + field + "' cannot be used in $aggregate", groupBy(field));
            for (String function : List.of("count", "countDistinct", "sum")) {
                assertRefused("Field '" + field + "' cannot be used in $aggregate",
                        Map.of("$aggregate", Map.of("n", Map.of("function", function, "field", field))));
            }
        }
        assertAccepted(groupBy("name"));
        assertAccepted(groupBy("category"));
        assertAccepted(groupBy("category.name"));
    }

    @Test
    void largeObjectsCannotBeCompared() {
        assertRefused("Field 'text' cannot be grouped by", groupBy("text"));
        assertRefused("Field 'text' cannot be counted",
                Map.of("$aggregate", Map.of("n", Map.of("function", "countDistinct", "field", "text"))));
        assertAccepted(Map.of("$aggregate", Map.of("n", Map.of("function", "count", "field", "text"))));
    }

    @Test
    void havingHasTheLimitsOfWhere() {
        Map<String, Object> condition = Map.of("n", Map.of("$gt", 1));
        Object nested = condition;
        for (int depth = 1; depth <= 4; depth++) {
            nested = Map.of(depth % 2 == 0 ? "$and" : "$or", List.of(nested, condition));
            Map<String, Object> body = Map.of("$aggregate", Map.of("n", COUNT), "$having", nested);
            if (depth <= 3) {
                assertAccepted(body);
            } else {
                assertRefused("$having is nested too deep (max 3)", body);
            }
        }
        assertRefused("too many conditions in $having (max 4)",
                Map.of("$aggregate", Map.of("n", COUNT), "$having", Map.of("$or", java.util.Collections.nCopies(5, condition))));
        assertRefused("too many query conditions: 5 (max 4)", Map.of("$aggregate", Map.of("n", COUNT),
                "$where", Map.of("$or", java.util.Collections.nCopies(5, Map.of("name", "a")))));
    }

    @Test
    void groupsAndNumbersAreLimited() {
        List<Map<String, Object>> groups = new ArrayList<>();
        for (String field : List.of("id", "name", "amount", "category", "category.name")) {
            groups.add(Map.of("field", field));
        }
        assertAccepted(Map.of("$aggregate", Map.of("n", COUNT), "$groupBy", groups));
        groups.add(Map.of("field", "category.id"));
        assertRefused("$groupBy takes at most 5 fields", Map.of("$aggregate", Map.of("n", COUNT), "$groupBy", groups));

        Map<String, Object> numbers = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) {
            numbers.put("n" + i, COUNT);
        }
        assertAccepted(Map.of("$aggregate", numbers));
        numbers.put("n10", COUNT);
        assertRefused("$aggregate takes at most 10 entries", Map.of("$aggregate", numbers));
    }

    private static Map<String, Object> groupBy(String field) {
        return Map.of("$groupBy", List.of(Map.of("field", field)), "$aggregate", Map.of("n", COUNT));
    }

    private void assertAccepted(Map<String, Object> body) {
        assertDoesNotThrow(() -> validator.validate(parse(body)));
    }

    private void assertRefused(String message, Map<String, Object> body) {
        assertEquals(message, assertThrows(BadRequestException.class, () -> validator.validate(parse(body))).getMessage());
    }

    private static AggregateQuery parse(Map<String, Object> body) throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder category = builder.entity("Category");
        category.keyField("id", "ID", ColumnType.VARCHAR);
        category.field("name", "NAME", ColumnType.VARCHAR);
        category.field("hidden", "HIDDEN", ColumnType.INTEGER).serializable(false);
        EntityBuilder product = builder.entity("Product");
        product.keyField("id", "ID", ColumnType.VARCHAR);
        product.field("name", "NAME", ColumnType.VARCHAR);
        product.field("amount", "AMOUNT", ColumnType.INTEGER);
        product.field("text", "TEXT", ColumnType.CLOB);
        product.field("hidden", "HIDDEN", ColumnType.INTEGER).serializable(false);
        product.field("secret", "SECRET", ColumnType.INTEGER).sensitive(true);
        product.field("category", "CATEGORY_ID", ColumnType.VARCHAR).associateWith(category.keyFields().iterator().next());
        EntityMetadata entity = builder.build().findEntityMetadata("Product");
        return new StructureToAggregate().parse(entity, new MapStructureReader(body), 100, 20);
    }
}

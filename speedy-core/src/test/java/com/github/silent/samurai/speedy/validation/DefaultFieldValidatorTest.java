package com.github.silent.samurai.speedy.validation;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyInt;
import com.github.silent.samurai.speedy.models.SpeedyText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultFieldValidatorTest {

    private final DefaultFieldValidator validator = new DefaultFieldValidator();

    @Test
    void validateCreateThrowsWhenRequiredFieldIsMissing() throws Exception {
        EntityMetadata metadata = requiredNameMetadata();
        SpeedyEntity entity = new SpeedyEntity(metadata);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> validator.validateCreate(metadata, entity));

        assertEquals(400, exception.getStatus());
        assertTrue(exception.getMessage().contains("name is required"));
    }

    @Test
    void validateCreatePassesWhenRequiredFieldIsPopulated() throws Exception {
        EntityMetadata metadata = requiredNameMetadata();
        SpeedyEntity entity = new SpeedyEntity(metadata);
        entity.put("name", new SpeedyText("Speedy"));

        assertDoesNotThrow(() -> validator.validateCreate(metadata, entity));
    }

    @ParameterizedTest
    @CsvSource({"small,32767,-32768", "normal,2147483647,-2147483648", "large,9223372036854775807,-9223372036854775808"})
    void acceptsEveryNumberTheColumnCanHold(String field, long max, long min) throws Exception {
        for (long number : new long[]{max, 0, min}) {
            assertDoesNotThrow(() -> checkSchema(field, new SpeedyInt(number)));
        }
    }

    @ParameterizedTest
    @CsvSource({"small,32768", "small,-32769", "normal,2147483648", "normal,-2147483649", "normal,4294967297"})
    void refusesANumberTheColumnWouldCut(String field, long number) {
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> checkSchema(field, new SpeedyInt(number)));

        assertTrue(exception.getMessage().startsWith(field + " must be between "), exception.getMessage());
    }

    /// The foreign key column holds the key, so a key that is cut would link to another row.
    @Test
    void refusesALinkToAKeyTheColumnWouldCut() throws Exception {
        SpeedyEntity linked = new SpeedyEntity(numbers().findEntityMetadata("Owner"));
        linked.put("id", new SpeedyInt(4294967297L));

        BadRequestException exception = assertThrows(BadRequestException.class, () -> checkSchema("owner", linked));

        assertTrue(exception.getMessage().startsWith("owner.id must be between "), exception.getMessage());
    }

    private void checkSchema(String field, SpeedyValue value) throws Exception {
        SpeedyEntity entity = new SpeedyEntity(numbers().findEntityMetadata("Numbers"));
        entity.put(field, value);
        validator.validateSchemaConstraints(entity.getMetadata(), entity);
    }

    private static MetaModel numbers() throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        builder.entity("Owner").keyField("id", "ID", ColumnType.INTEGER);
        EntityBuilder numbers = builder.entity("Numbers");
        numbers.keyField("id", "ID", ColumnType.INTEGER);
        numbers.field("small", "SMALL", ColumnType.SMALLINT);
        numbers.field("normal", "NORMAL", ColumnType.INTEGER);
        numbers.field("large", "LARGE", ColumnType.BIGINT);
        numbers.field("owner", "OWNER_ID", ColumnType.INTEGER).associateWith("Owner", "id");
        return builder.build();
    }

    private static EntityMetadata requiredNameMetadata() throws Exception {
        EntityBuilder entity = MetadataBuilder.builder().entity("ValidationTarget");
        entity.field("name", "NAME", ColumnType.VARCHAR)
                .nullable(false)
                .required(true);
        return entity.build();
    }
}

package com.github.silent.samurai.speedy.docs;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.EnumMode;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.DynamicEnum;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OASGeneratorTest {

    private enum Level {LOW, HIGH}

    /// The database may store names while clients use numbers, or the other way round. Only what clients
    /// use belongs in the document.
    @ParameterizedTest(name = "stored as {0}, used by clients as {1}")
    @CsvSource({
            "STRING,  STRING,  string,",
            "ORDINAL, STRING,  string,",
            "STRING,  ORDINAL, integer, int64",
            "ORDINAL, ORDINAL, integer, int64",
    })
    void enumsAreDescribedAsClientsSeeThem(EnumMode stored, EnumMode seenByClients, String type, String format)
            throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder tasks = builder.entity("Task");
        tasks.keyField("id", "ID", ColumnType.VARCHAR);
        tasks.field("level", "LEVEL", ColumnType.VARCHAR)
                .enumField(stored, seenByClients, DynamicEnum.of(Level.class));

        Schema<?> schema = OASGenerator.generateBasicSchema(
                builder.build().findEntityMetadata("Task").field("level"));

        assertEquals(new Schema<>().type(type).format(format), schema);
    }
}

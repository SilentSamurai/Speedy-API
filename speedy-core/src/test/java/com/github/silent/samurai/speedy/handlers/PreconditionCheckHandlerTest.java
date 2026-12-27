package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.interfaces.backend.ExpectedVersion;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.models.*;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class PreconditionCheckHandlerTest {

    @Test
    void ifMatchUsesThePreflightedRowWithoutRefetching() throws Exception {
        QueryProcessor queryProcessor = mock(QueryProcessor.class);

        new PreconditionCheckHandler().process(contextFor("W/\"version-1\"", queryProcessor));

        verifyNoInteractions(queryProcessor);
    }

    /// The matched version is handed on so the write can insist on it; `*` accepts any version, so
    /// there is nothing to insist on.
    @Test
    void publishesTheMatchedVersionUnlessAnyVersionIsAccepted() throws Exception {
        SpeedyContext tagged = contextFor("W/\"other\", W/\"version-1\"", mock(QueryProcessor.class));
        new PreconditionCheckHandler().process(tagged);
        assertEquals("version-1", tagged.get(ExpectedVersion.class).value().asText());

        SpeedyContext anyVersion = contextFor("*", mock(QueryProcessor.class));
        new PreconditionCheckHandler().process(anyVersion);
        assertFalse(anyVersion.has(ExpectedVersion.class));
    }

    private static SpeedyContext contextFor(String ifMatch, QueryProcessor queryProcessor) {
        EntityMetadata entityMetadata = mock(EntityMetadata.class);
        FieldMetadata versionField = mock(FieldMetadata.class);
        when(entityMetadata.getVersionField()).thenReturn(Optional.of(versionField));

        SpeedyEntityKey key = mock(SpeedyEntityKey.class);
        SpeedyEntity row = new SpeedyEntity(entityMetadata);
        row.put(versionField, new SpeedyText("version-1"));
        SpeedyDeleteBody body = SpeedyDeleteBody.builder().keys(List.of(key)).build();

        SpeedyQueryImpl query = mock(SpeedyQueryImpl.class);
        when(query.getFrom()).thenReturn(entityMetadata);
        SpeedyUriContext uriContext = mock(SpeedyUriContext.class);
        when(uriContext.getParsedQuery()).thenReturn(query);

        return new SpeedyContext()
                .put(SpeedyBody.class, body)
                .put(new SpeedyHeaders(Map.of("If-Match", ifMatch)))
                .put(new DbCheckEntities(Map.of(key, row)))
                .put(SpeedyUriContext.class, uriContext)
                .put(QueryProcessor.class, queryProcessor);
    }
}

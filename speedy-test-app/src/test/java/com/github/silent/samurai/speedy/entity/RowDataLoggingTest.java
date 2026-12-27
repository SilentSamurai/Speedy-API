package com.github.silent.samurai.speedy.entity;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.github.silent.samurai.speedy.SpeedyFactory;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.backend.DefaultQueryProcessor;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyText;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// At INFO and above — what an application logs in production — a create must not write out the
/// values it stored, nor the ones it failed to store.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class RowDataLoggingTest {

    private static final String SECRET = "secret-value-7f3a";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SpeedyFactory speedyFactory;

    private final Logger speedyLogger = (Logger) LoggerFactory.getLogger("com.github.silent.samurai.speedy");
    private final ListAppender<ILoggingEvent> captured = new ListAppender<>();

    @BeforeEach
    void capture() {
        captured.start();
        speedyLogger.addAppender(captured);
    }

    @AfterEach
    void release() {
        speedyLogger.detachAppender(captured);
    }

    @Test
    void aSuccessfulCreateLogsTheKeyButNotTheRow() {
        SpeedyTest speedy = SpeedyTest.mockMvc(mvc);
        String id = speedy.create("Employee").field("name", SECRET).field("salary", 1.0).execute()
                .expectOk().jsonPath("$.payload[0].id");
        speedy.delete("Employee").key("id", id).execute().expectOk();

        assertTrue(captured.list.stream().anyMatch(event -> event.getFormattedMessage().contains(id)),
                "the created row should still be identifiable from the log");
        assertNothingLogged();
    }

    /// Whatever fails an insert gets logged with its causes, so the row must not be in their messages.
    /// The name is taken; the description is only along for the ride. Goes to the query processor
    /// directly because a PRE_INSERT handler of the test application replaces the description.
    @Test
    void aFailedInsertDoesNotQuoteTheRow() throws Exception {
        ISpeedyConfiguration configuration = speedyFactory.getConfiguration();
        EntityMetadata product = speedyFactory.getMetaModel().findEntityMetadata("Product");
        SpeedyEntity category = new SpeedyEntity(speedyFactory.getMetaModel().findEntityMetadata("Category"));
        category.put(category.getMetadata().field("id"), new SpeedyText("1"));
        SpeedyEntity row = new SpeedyEntity(product);
        row.put(product.field("name"), new SpeedyText("Product 1"));
        row.put(product.field("description"), new SpeedyText(SECRET));
        row.put(product.field("category"), category);
        DefaultQueryProcessor queryProcessor = new DefaultQueryProcessor(
                configuration.queryBackend(configuration.dataSourcePerReq(), configuration.getDialect()));

        BadRequestException failure = assertThrows(BadRequestException.class,
                () -> queryProcessor.create(List.of(row)));

        assertNotNull(failure.getCause(), "the database's own error should still be attached");
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(SECRET), "row data quoted by: " + t);
        }
    }

    private void assertNothingLogged() {
        List<String> leaks = captured.list.stream()
                .filter(event -> event.getLevel().isGreaterOrEqual(Level.INFO))
                .filter(event -> event.getFormattedMessage().contains(SECRET) || mentions(event.getThrowableProxy()))
                .map(event -> event.getLevel() + " " + event.getLoggerName() + ": " + event.getFormattedMessage())
                .toList();
        assertTrue(leaks.isEmpty(), () -> "row data was logged by: " + leaks);
    }

    private static boolean mentions(IThrowableProxy throwable) {
        for (IThrowableProxy t = throwable; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(SECRET)) {
                return true;
            }
        }
        return false;
    }
}

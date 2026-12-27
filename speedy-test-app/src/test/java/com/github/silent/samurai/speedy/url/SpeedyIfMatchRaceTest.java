package com.github.silent.samurai.speedy.url;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.advice.TestControllerAdvice;
import com.github.silent.samurai.speedy.annotations.SpeedyEvent;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.client.test.SpeedyTestResult;
import com.github.silent.samurai.speedy.config.SpeedyConfig;
import com.github.silent.samurai.speedy.enums.SpeedyEventType;
import com.github.silent.samurai.speedy.events.EntityEvents;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.ISpeedyEventHandler;
import com.github.silent.samurai.speedy.interfaces.ISpeedyRegistry;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.repositories.NoteRepository;
import com.github.silent.samurai.speedy.validation.SpeedyValidation;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// `If-Match` must protect against a write that lands *after* the tag was checked, not only against
/// one that landed before the request arrived.
///
/// The interleaving is forced rather than raced: PRE_UPDATE / PRE_DELETE events fire after the
/// precondition check and before the write, so a competing request issued from one lands exactly in
/// the window a concurrent client would have to hit by luck. That keeps the test deterministic on
/// every database, including those that serialize writers.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(SpeedyIfMatchRaceTest.CompetingWriteConfiguration.class)
class SpeedyIfMatchRaceTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private NoteRepository noteRepository;

    @Autowired
    private CompetingWrite competingWrite;

    private SpeedyTest speedy;

    @BeforeEach
    void setUp() {
        speedy = SpeedyTest.mockMvc(mvc);
    }

    @AfterEach
    void cleanup() {
        competingWrite.next.set(null);
        noteRepository.deleteAll();
    }

    @Test
    void patch_rowChangedAfterTheCheck_returns412AndKeepsTheOtherWrite() {
        SpeedyTestResult created = createNote("original");
        String id = idOf(created);
        competingWrite.next.set(() -> patchTitle(id, "winner", created.etag()).expectOk());

        patchTitle(id, "loser", created.etag()).expectPreconditionFailed();

        expectTitle(id, "winner");
    }

    @Test
    void put_rowChangedAfterTheCheck_returns412AndKeepsTheOtherWrite() throws Exception {
        SpeedyTestResult created = createNote("original");
        String id = idOf(created);
        competingWrite.next.set(() -> patchTitle(id, "winner", created.etag()).expectOk());

        mvc.perform(put(SpeedyConstants.URI + "/Note/$update")
                        .header("If-Match", created.etag())
                        .content("{\"id\":\"" + id + "\",\"title\":\"loser\"}")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isPreconditionFailed());

        expectTitle(id, "winner");
    }

    @Test
    void delete_rowChangedAfterTheCheck_returns412AndKeepsTheRow() {
        SpeedyTestResult created = createNote("original");
        String id = idOf(created);
        competingWrite.next.set(() -> patchTitle(id, "winner", created.etag()).expectOk());

        speedy.delete("Note").key("id", id).header("If-Match", created.etag()).execute()
                .expectPreconditionFailed();

        expectTitle(id, "winner");
    }

    /// `If-Match: *` asks only that the row exists, so a concurrent change does not fail it.
    @Test
    void patch_ifMatchStar_rowChangedAfterTheCheck_returns200() {
        SpeedyTestResult created = createNote("original");
        String id = idOf(created);
        competingWrite.next.set(() -> patchTitle(id, "first", created.etag()).expectOk());

        patchTitle(id, "second", "*").expectOk();

        assertNull(competingWrite.next.get(), "the competing write must have run");
        expectTitle(id, "second");
    }

    private SpeedyTestResult createNote(String title) {
        return speedy.create("Note").field("title", title).execute().expectOk();
    }

    private String idOf(SpeedyTestResult result) {
        return result.jsonPath("$.payload[0].id");
    }

    private SpeedyTestResult patchTitle(String id, String title, String ifMatch) {
        return speedy.update("Note").key("id", id).field("title", title)
                .header("If-Match", ifMatch).execute();
    }

    private void expectTitle(String id, String title) {
        speedy.get("Note").key("id", id).execute().expectOk()
                .expectJsonPath("$.payload[0].title", equalTo(title));
    }

    /// Runs one queued action the next time a Note is about to be written. One-shot, because the
    /// action is itself a write that fires the same event.
    public static class CompetingWrite implements ISpeedyEventHandler {

        final AtomicReference<Runnable> next = new AtomicReference<>();

        @SpeedyEvent(value = "Note", eventType = {SpeedyEventType.PRE_UPDATE, SpeedyEventType.PRE_DELETE})
        public void beforeWrite(SpeedyEntity note) {
            Runnable action = next.getAndSet(null);
            if (action != null) {
                action.run();
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CompetingWriteConfiguration {

        @Bean
        CompetingWrite competingWrite() {
            return new CompetingWrite();
        }

        @Bean
        @Primary
        ISpeedyConfiguration competingWriteSpeedyConfiguration(
                EntityManagerFactory entityManagerFactory, SpeedyValidation speedyValidation,
                EntityEvents entityEvents, TestControllerAdvice testControllerAdvice,
                DataSource dataSource, Environment environment, CompetingWrite competingWrite) {
            return new SpeedyConfig(entityManagerFactory, speedyValidation, entityEvents,
                    testControllerAdvice, dataSource, environment) {
                @Override
                public void register(ISpeedyRegistry registry) {
                    super.register(registry);
                    registry.registerEventHandler(competingWrite);
                }
            };
        }
    }
}

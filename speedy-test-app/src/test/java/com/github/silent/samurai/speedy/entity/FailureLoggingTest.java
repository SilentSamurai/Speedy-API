package com.github.silent.samurai.speedy.entity;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.silent.samurai.speedy.SpeedyFactory;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// A request the caller got wrong takes one line in the log. A failure of the server is an error with
/// its stack trace.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class FailureLoggingTest {

    @Autowired
    private MockMvc mockMvc;

    private final Logger logger = (Logger) LoggerFactory.getLogger(SpeedyFactory.class);
    private final ListAppender<ILoggingEvent> captured = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void capture() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        captured.start();
        logger.addAppender(captured);
    }

    @AfterEach
    void release() {
        logger.detachAppender(captured);
        logger.setLevel(levelBefore);
    }

    @Test
    void aRefusedRequestTakesOneLine() throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category?nmae=x")))
                .andExpect(status().isBadRequest());

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(event.getFormattedMessage())
                .startsWith("GET /speedy/v1/Category refused with 400: ")
                .contains("nmae")
                .doesNotContain("caused by");
    }

    @Test
    void debugAddsTheStackTrace() throws Exception {
        logger.setLevel(Level.DEBUG);

        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category?nmae=x")))
                .andExpect(status().isBadRequest());

        assertThat(captured.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.DEBUG);
        assertThat(captured.list.get(1).getThrowableProxy()).isNotNull();
    }

    /// The response only says "Invalid Request", so the log is the one place that names the constraint.
    @Test
    void aViolatedConstraintNamesTheErrorOfTheDatabase() throws Exception {
        String category = "[{\"name\":\"failure-logging-" + System.nanoTime() + "\"}]";
        mockMvc.perform(post(URI.create(SpeedyConstants.URI + "/Category/$create"))
                .contentType(MediaType.APPLICATION_JSON).content(category)).andExpect(status().isOk());

        mockMvc.perform(post(URI.create(SpeedyConstants.URI + "/Category/$create"))
                        .contentType(MediaType.APPLICATION_JSON).content(category))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid Request"));

        ILoggingEvent event = onlyEvent();
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(event.getFormattedMessage())
                .startsWith("POST /speedy/v1/Category/$create refused with 400: Invalid Request, caused by ")
                .containsIgnoringCase("exception: ")
                .containsPattern("(?i)unique|duplicate") // MySQL only says "Duplicate entry"
                .doesNotContainPattern("\\R");
    }

    /// Text of the caller must not be able to look like a log entry of its own, or fill the log.
    @Test
    void textOfTheCallerStaysOnTheLineAndIsCut() throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category?a%0D%0AERROR%E2%80%A8forged=x")))
                .andExpect(status().isBadRequest());
        assertThat(onlyEvent().getFormattedMessage()).contains("a ERROR forged").doesNotContainPattern("\\R");

        captured.list.clear();
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/Category?" + "a".repeat(1500) + "=x")))
                .andExpect(status().isBadRequest());
        assertThat(onlyEvent().getFormattedMessage()).hasSizeLessThan(600).contains("aaaa");
    }

    @Test
    void aFailureOfTheServerKeepsItsStackTrace() throws Exception {
        mockMvc.perform(post(URI.create(SpeedyConstants.URI + "/Category/$create"))
                        .contentType(MediaType.APPLICATION_JSON).content("[{\"name\":\"generic-error-trigger\"}]"))
                .andExpect(status().isInternalServerError());

        ILoggingEvent event = onlyEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy()).isNotNull();
        assertThat(event.getFormattedMessage()).isEqualTo("POST /speedy/v1/Category/$create failed with 500");
    }

    private ILoggingEvent onlyEvent() {
        List<ILoggingEvent> events = captured.list;
        assertThat(events).hasSize(1);
        return events.get(0);
    }
}

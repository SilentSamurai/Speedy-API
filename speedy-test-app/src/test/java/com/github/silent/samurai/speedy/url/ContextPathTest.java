package com.github.silent.samurai.speedy.url;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// An application can run below a path of its own, as with `server.servlet.context-path=/shop`. Speedy
/// must find its base path behind it, and must look for it only once.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class ContextPathTest {

    private static final String SHOP = "/shop";

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"/$metadata", "/%24metadata", "/$metadata?x=/speedy/v1/Category"})
    void metadataIsTheSameBelowAContextPath(String path) throws Exception {
        String expected = mockMvc.perform(get(URI.create(SpeedyConstants.URI + "/$metadata")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        mockMvc.perform(get(URI.create(SHOP + SpeedyConstants.URI + path)).contextPath(SHOP))
                .andExpect(status().isOk())
                .andExpect(content().json(expected));
    }

    @Test
    void entitiesAreFoundBelowAContextPath() throws Exception {
        mockMvc.perform(get(URI.create(SHOP + SpeedyConstants.URI + "/Category?id=1")).contextPath(SHOP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload", hasSize(1)));

        mockMvc.perform(post(URI.create(SHOP + SpeedyConstants.URI + "/Category/$query")).contextPath(SHOP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"$from\":\"Category\",\"$where\":{\"id\":\"1\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload", hasSize(1)));
    }

    /// A rule of the application for `/speedy/v1/Category/**` does not match such a URL, so it must not
    /// lead to the entity either.
    @ParameterizedTest
    @ValueSource(strings = {"/speedy/v1/Category", "/anything/speedy/v1/Category", "/Product/speedy/v1/Category",
            "/speedy/v1/$metadata", "/anything/speedy/v1/$metadata"})
    void aRepeatedBasePathDoesNotReachAnEntity(String path) throws Exception {
        mockMvc.perform(get(URI.create(SpeedyConstants.URI + path)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(URI.create(SHOP + SpeedyConstants.URI + path)).contextPath(SHOP))
                .andExpect(status().isBadRequest());
    }
}

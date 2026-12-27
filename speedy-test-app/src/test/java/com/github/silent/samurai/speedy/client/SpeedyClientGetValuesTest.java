package com.github.silent.samurai.speedy.client;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.client.spring.RestTemplateTransport;
import com.github.silent.samurai.speedy.client.test.MockMvcTransport;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.client.transport.JdkHttpTransport;
import com.github.silent.samurai.speedy.client.transport.SpeedyTransport;
import com.github.silent.samurai.speedy.entity.Category;
import com.github.silent.samurai.speedy.repositories.CategoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.web.servlet.MockMvc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// A value passed to {@code get(..).key(..)} must find the row holding exactly that value, through
/// every transport the client ships. Two of them talk to a real server here, because what matters is
/// the request line that goes over the wire.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class SpeedyClientGetValuesTest {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categoryRepository;

    private String createdId;

    @AfterEach
    void cleanup() {
        if (createdId != null) {
            categoryRepository.deleteById(createdId);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "client two words", "client R&D", "client a=b", "client 50% off?", "client C++ #1", "client O'Neil",
            "client back\\slash", "client {braces}", "client %26 literal", "client \u00e9t\u00e9",
            "$client", "'client quoted'", " client padded "
    })
    void aKeyFindsTheRowHoldingExactlyThatValue(String name) {
        Map<String, SpeedyTransport> transports = new LinkedHashMap<>();
        transports.put("JDK", new JdkHttpTransport());
        transports.put("RestTemplate", new RestTemplateTransport());
        transports.put("MockMvc", new MockMvcTransport(mvc));
        createdId = connect(transports.get("JDK")).create("Category").field("name", name).execute()
                .first(Category.class).getId();

        transports.forEach((label, transport) -> {
            List<Category> found = connect(transport).get("Category").key("name", name).execute()
                    .list(Category.class);

            assertEquals(1, found.size(), label);
            assertEquals(name, found.get(0).getName(), label);
        });

        // The assertion-style test client builds its own requests.
        SpeedyTest.mockMvc(mvc).get("Category").key("name", name).execute().expectOk()
                .expectJsonPath("$.payload.length()", equalTo(1))
                .expectJsonPath("$.payload[0].name", equalTo(name));
    }

    private Speedy connect(SpeedyTransport transport) {
        return Speedy.builder().baseUrl("http://localhost:" + port).transport(transport).build();
    }
}

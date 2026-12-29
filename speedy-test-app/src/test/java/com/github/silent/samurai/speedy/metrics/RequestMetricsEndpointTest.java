package com.github.silent.samurai.speedy.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// What an application sees that added Actuator and the Prometheus registry and opened the endpoint, as
/// `docs/metrics.md` describes.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class,
        properties = "management.endpoints.web.exposure.include=health,prometheus")
@AutoConfigureMockMvc
@AutoConfigureObservability
class RequestMetricsEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void everyOperationHasItsOwnSeries() throws Exception {
        String name = "metrics-" + System.nanoTime();
        String created = send(HttpMethod.POST, "/Category/$create", "[{\"name\":\"" + name + "\"}]", 200);
        String id = new ObjectMapper().readTree(created).findValue("id").asText();
        String key = "{\"id\":\"" + id + "\"";

        send(HttpMethod.GET, "/Category?id=" + id, null, 200);
        send(HttpMethod.POST, "/Category/$query", "{\"$from\":\"Category\"}", 200);
        send(HttpMethod.POST, "/Category/$query", "{\"$from\":\"Category\"}", 200);
        send(HttpMethod.POST, "/Category/$aggregate", "{\"$aggregate\":{\"all\":{\"function\":\"count\"}}}", 200);
        send(HttpMethod.PATCH, "/Category/$update", key + ",\"name\":\"" + name + "-a\"}", 200);
        send(HttpMethod.PUT, "/Category/$update", key + ",\"name\":\"" + name + "-b\"}", 200);
        send(HttpMethod.DELETE, "/Category/$delete", "[" + key + "}]", 200);
        send(HttpMethod.GET, "/$metadata", null, 200);
        send(HttpMethod.GET, "/Category?nmae=x", null, 400);
        send(HttpMethod.GET, "/" + name, null, 400);

        List<String> page = prometheusPage();
        assertThat(page).contains(
                count("Category", "create", 200) + " 1",
                count("Category", "get", 200) + " 1",
                count("Category", "query", 200) + " 2",
                count("Category", "aggregate", 200) + " 1",
                count("Category", "update", 200) + " 1",
                count("Category", "replace", 200) + " 1",
                count("Category", "delete", 200) + " 1",
                count("none", "metadata", 200) + " 1",
                count("Category", "get", 400) + " 1",
                count("none", "get", 400) + " 1");
        assertThat(page).noneMatch(line -> line.contains(name) || line.contains(id));
        assertThat(page)
                .anyMatch(line -> line.startsWith("speedy_requests_seconds_sum{entity=\"Category\""))
                .anyMatch(line -> line.startsWith("speedy_requests_seconds_max{entity=\"Category\""))
                .anyMatch(line -> line.startsWith("speedy_requests_active_seconds"));
    }

    private static String count(String entity, String operation, int status) {
        return "speedy_requests_seconds_count{entity=\"%s\",error=\"none\",operation=\"%s\",status=\"%d\"}"
                .formatted(entity, operation, status);
    }

    private String send(HttpMethod method, String path, String body, int expectedStatus) throws Exception {
        var request = request(method, URI.create(SpeedyConstants.URI + path));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request).andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
    }

    private List<String> prometheusPage() throws Exception {
        String page = mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return Stream.of(page.split("\n")).filter(line -> line.startsWith("speedy_")).toList();
    }
}

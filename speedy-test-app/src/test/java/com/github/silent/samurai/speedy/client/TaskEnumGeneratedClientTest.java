package com.github.silent.samurai.speedy.client;

import com.github.silent.samurai.speedy.TestApplication;
import org.junit.jupiter.api.Test;
import org.openapitools.client.ApiClient;
import org.openapitools.client.api.TaskApi;
import org.openapitools.client.model.CreateTaskRequest;
import org.openapitools.client.model.Task;
import org.openapitools.client.model.TaskKey;
import org.openapitools.client.model.UpdateTaskRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// The client that the OpenAPI generator makes from {@code api-docs.json}. It can only send what the
/// document says, so it shows whether the server accepts the described types.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class TaskEnumGeneratedClientTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void theGeneratedClientWritesAndReadsNumberAndTextEnums() {
        TaskApi api = new TaskApi(new ApiClient(new RestTemplate(new MockMvcClientHttpRequestFactory(mvc))));
        String title = "generated-" + UUID.randomUUID();

        TaskKey key = api.bulkCreateTask(List.of(
                new CreateTaskRequest().title(title).priority("LOW").difficulty(0L))).getPayload().get(0);
        try {
            assertTask(api.getTask(key.getId()).getPayload(), title, "LOW", 0L);

            List<Task> updated = api.updateTask(List.of(
                    new UpdateTaskRequest().id(key.getId()).priority("HIGH").difficulty(2L))).getPayload();
            assertTask(updated, title, "HIGH", 2L);
            assertTask(api.getTask(key.getId()).getPayload(), title, "HIGH", 2L);
        } finally {
            api.bulkDeleteTask(List.of(key));
        }

        assertEquals(List.of(), api.queryTask(Map.of("$where", Map.of("title", title))).getPayload());
    }

    private static void assertTask(List<Task> tasks, String title, String priority, Long difficulty) {
        assertEquals(1, tasks.size());
        Task task = tasks.get(0);
        assertEquals(title, task.getTitle());
        assertEquals(priority, task.getPriority());
        assertEquals(difficulty, task.getDifficulty());
    }
}

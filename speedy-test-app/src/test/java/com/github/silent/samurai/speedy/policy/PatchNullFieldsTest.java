package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.enums.SpeedyEndpoint;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

import static com.github.silent.samurai.speedy.policy.PolicyBuilder.allowByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyBuilder.denyByDefault;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/// In a PATCH, {@code null} means "not sent". Client libraries generated from the OpenAPI document
/// build an object whose unset fields are null and send all of it, so a null that cleared its field
/// would erase everything the caller did not mention.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class PatchNullFieldsTest {

    private static final SpeedyAuthContext ANYTHING = allowByDefault().build();

    @Autowired
    private MockMvc mvc;

    /// Undone in reverse, so that a row goes before the one it refers to.
    private final Deque<String[]> created = new ArrayDeque<>();

    @AfterEach
    void removeRows() throws Exception {
        while (!created.isEmpty()) {
            String[] row = created.pop();
            send(HttpMethod.DELETE, row[0], SpeedyEndpoint.DELETE, "[{\"id\":\"" + row[1] + "\"}]", ANYTHING, 200);
        }
    }

    /// User has a {@code PRE_UPDATE} handler that takes a {@code User}, and copying that object back
    /// is a second place where a field the request left out could turn into a null.
    @Test
    void nullLeavesTheFieldAlone() throws Exception {
        JsonNode before = createUser();

        send(HttpMethod.PATCH, "User", SpeedyEndpoint.UPDATE, onlyNameSet(before), ANYTHING, 200);

        assertOnlyNameChanged(before);
    }

    /// A null that writes nothing must not need permission to write either.
    @Test
    void nullNeedsNoPermissionForTheField() throws Exception {
        JsonNode before = createUser();
        SpeedyAuthContext mayRename = denyByDefault()
                .allow("read-users", PermissionType.READ, "User.*")
                .allow("rename-users", PermissionType.UPDATE, "User.name")
                .build();

        send(HttpMethod.PATCH, "User", SpeedyEndpoint.UPDATE, onlyNameSet(before), mayRename, 200);

        assertOnlyNameChanged(before);
        String realValue = "{\"id\":\"" + before.path("id").asText() + "\",\"loginCount\":8}";
        send(HttpMethod.PATCH, "User", SpeedyEndpoint.UPDATE, realValue, mayRename, 403);
    }

    @Test
    void nullLeavesAnAssociationAlone() throws Exception {
        String categoryId = create("Category", "{\"name\":\"" + unique() + "\"}");
        String id = create("FkNullEntity",
                "{\"name\":\"" + unique() + "\",\"category\":{\"id\":\"" + categoryId + "\"}}");

        send(HttpMethod.PATCH, "FkNullEntity", SpeedyEndpoint.UPDATE,
                "{\"id\":\"" + id + "\",\"name\":\"renamed\",\"category\":null}", ANYTHING, 200);

        JsonNode after = read("FkNullEntity", id);
        assertEquals("renamed", after.path("name").asText());
        assertEquals(categoryId, after.path("category").path("id").asText());
    }

    private JsonNode createUser() throws Exception {
        String unique = unique();
        return read("User", create("User", """
                {"name":"%1$s","phoneNo":"%1$s","email":"%1$s@example.com","type":"regular",
                 "loginCount":7,"lastLoginDate":"2024-01-02"}
                """.formatted(unique)));
    }

    /// The stored user as a generated client would send it to change the name: every property
    /// present, null unless the caller set it.
    private static String onlyNameSet(JsonNode user) {
        ObjectNode body = CommonUtil.json().createObjectNode();
        user.fieldNames().forEachRemaining(body::putNull);
        body.set("id", user.get("id"));
        body.put("name", "renamed");
        return body.toString();
    }

    private void assertOnlyNameChanged(JsonNode before) throws Exception {
        JsonNode after = read("User", before.path("id").asText());
        ObjectNode expected = before.deepCopy();
        expected.put("name", "renamed");
        expected.set("updatedAt", after.get("updatedAt")); // stamped by the PRE_UPDATE handler
        assertEquals(expected, after);
    }

    private String create(String entity, String body) throws Exception {
        String id = send(HttpMethod.POST, entity, SpeedyEndpoint.CREATE, "[" + body + "]", ANYTHING, 200)
                .path("payload").path(0).path("id").asText();
        created.push(new String[]{entity, id});
        return id;
    }

    private JsonNode read(String entity, String id) throws Exception {
        String query = "{\"$from\":\"" + entity + "\",\"$where\":{\"id\":\"" + id + "\"}}";
        return send(HttpMethod.POST, entity, SpeedyEndpoint.QUERY, query, ANYTHING, 200).path("payload").path(0);
    }

    private JsonNode send(HttpMethod method, String entity, SpeedyEndpoint endpoint, String body,
                          SpeedyAuthContext authContext, int expectedStatus) throws Exception {
        MockHttpServletResponse response = mvc.perform(
                        request(method, SpeedyConstants.URI + "/" + entity + "/" + endpoint.suffix())
                                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, authContext)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andReturn().getResponse();
        assertEquals(expectedStatus, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString());
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 13);
    }
}

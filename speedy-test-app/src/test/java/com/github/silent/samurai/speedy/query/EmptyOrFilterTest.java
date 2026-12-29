package com.github.silent.samurai.speedy.query;

import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyTestConfiguration;
import com.github.silent.samurai.speedy.policy.SpeedyAuthContext;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// An application that builds a list of alternatives may end up with none. No row meets one of none, but
/// most likely something went wrong, so the request is refused. It must never return every row.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class EmptyOrFilterTest {

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$or\": []}",
            "{\"or\": []}",
            "{\"$or\": {}}",
            "{\"$and\": [{\"name\": {\"$ne\": \"x\"}}, {\"$or\": []}]}",
            "{\"$or\": [{\"name\": \"x\"}, {\"$or\": []}]}",
            "{\"name\": {\"$or\": []}}"
    })
    void aFilterWithoutAlternativesIsRefused(String where) throws Exception {
        assertRefused(send(everything(), "$query", "{\"$where\": " + where + "}"));
        assertRefused(send(everything(), "$aggregate", "{\"$where\": " + where
                + ", \"$aggregate\": {\"rows\": {\"function\": \"count\"}}}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"$or\": []}",
            "{\"$or\": [{}]}",
            "{\"$and\": [{\"rows\": {\"$gt\": 0}}, {\"$or\": []}]}"
    })
    void aConditionOnGroupsWithoutAlternativesIsRefused(String having) throws Exception {
        assertRefused(send(everything(), "$aggregate", "{\"$groupBy\": [{\"field\": \"name\"}], \"$having\": " + having
                + ", \"$aggregate\": {\"rows\": {\"function\": \"count\"}}}"));
    }

    /// Every row meets all of no conditions.
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"$and\": []}"})
    void aFilterWithoutConditionsFindsEveryRow(String where) throws Exception {
        assertNotEquals(0, rows(send(everything(), "$query", "{\"$where\": " + where + "}")));
    }

    @Test
    void aRuleWithoutAlternativesGrantsNothing() throws Exception {
        QueryCondition none = new QueryCondition(Map.of("$or", List.of()));

        assertEquals(0, rows(send(PolicyBuilder.denyByDefault()
                .allow("none", PermissionType.READ, "Category.*", none).build(), "$query", "{}")));
    }

    private static void assertRefused(MockHttpServletResponse response) throws Exception {
        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertTrue(response.getContentAsString().contains("$or needs at least one condition"),
                response.getContentAsString());
    }

    private static int rows(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload").size();
    }

    private static SpeedyAuthContext everything() {
        return PolicyBuilder.allowByDefault().build();
    }

    private MockHttpServletResponse send(SpeedyAuthContext caller, String operation, String body) throws Exception {
        return mvc.perform(post(SpeedyConstants.URI + "/Category/" + operation)
                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }
}

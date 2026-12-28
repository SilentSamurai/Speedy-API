package com.github.silent.samurai.speedy.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.policy.model.SpeedyPolicy;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static com.github.silent.samurai.speedy.policy.PolicyBuilder.allowByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyBuilder.denyByDefault;
import static com.github.silent.samurai.speedy.policy.PolicyConditions.fieldEquals;
import static com.github.silent.samurai.speedy.policy.PolicyConditions.variable;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/// A number tells about the rows it was calculated from, and no field can be removed from it afterwards.
/// So a caller only gets numbers about rows and fields they may read.
///
/// Two invoices exist: one of 10 created by "me" and one of 100 created by "other".
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(PolicyTestConfiguration.class)
class AggregatePolicyTest {

    private static final SpeedyAuthContext EVERYTHING = allowByDefault().build();

    private final String run = "aggpol-" + UUID.randomUUID();
    private final List<String> invoices = new ArrayList<>();

    @Autowired
    private MockMvc mvc;

    private String customer;

    @BeforeEach
    void createInvoices() throws Exception {
        customer = create("Customer", "{\"name\":\"" + run + "\",\"phoneNo\":\"" + digits() + "\",\"altPhoneNo\":\"" + digits() + "\"}");
        for (String[] invoice : new String[][]{{"10", "me"}, {"100", "other"}}) {
            invoices.add(create("Invoice", "{\"customer\":{\"id\":\"" + customer + "\"},\"paid\":" + invoice[0]
                    + ",\"discount\":0,\"adjustment\":0,\"dueAmount\":1,\"notes\":\"" + run
                    + "\",\"invoiceDate\":\"2026-01-15T10:20:30\",\"createdBy\":\"" + invoice[1] + "\"}"));
        }
    }

    @AfterEach
    void deleteInvoices() throws Exception {
        for (String id : invoices) {
            send(EVERYTHING, delete("/speedy/v1/Invoice/$delete").content("[{\"id\":\"" + id + "\"}]"));
        }
        send(EVERYTHING, delete("/speedy/v1/Customer/$delete").content("[{\"id\":\"" + customer + "\"}]"));
    }

    // ---- rows ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"notes\":\"RUN\"}",
            "{\"$and\":[{\"notes\":\"RUN\"}]}",
            "{\"$or\":[{\"notes\":\"RUN\"}]}",
            "{\"$or\":[{\"notes\":\"RUN\"},{\"createdBy\":\"other\"}]}"
    })
    void aCallerLimitedToTheirOwnRowsGetsNumbersAboutThose(String filter) throws Exception {
        for (SpeedyAuthContext own : List.of(
                denyByDefault().allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "me")).build(),
                denyByDefault().principalId("me")
                        .allow("own", PermissionType.READ, "Invoice", fieldEquals("createdBy", variable("principal.id"))).build(),
                denyByDefault().allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "me"))
                        .allow("paid", PermissionType.READ, "Invoice.paid").build(),
                allowByDefault().allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "me")).build())) {
            JsonNode response = accepted(own, filter, "[{\"field\":\"createdBy\"}]", "sum", "paid");

            assertEquals(1, response.path("totalCount").asInt());
            assertEquals("me", response.path("payload").get(0).path("group").path("createdBy").asText());
            assertEquals(10, response.path("payload").get(0).path("totals").path("n").asInt());
            assertEquals(10, accepted(own, filter, "[]", "sum", "paid").path("payload").get(0).path("totals").path("n").asInt());
        }
    }

    /// As in {@code $query}, the filter of the request may name a variable too.
    @Test
    void theFilterMayUseAVariable() throws Exception {
        JsonNode payload = accepted(allowByDefault().principalId("other").build(),
                "{\"notes\":\"RUN\",\"createdBy\":\"${principal.id}\"}", "[]", "sum", "paid").path("payload");
        assertEquals(100, payload.get(0).path("totals").path("n").asInt());
    }

    @Test
    void severalRulesAboutRowsAddUp() throws Exception {
        SpeedyAuthContext two = denyByDefault()
                .allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "me"))
                .allow("shared", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "other")).build();

        assertEquals(110, total(two, "paid"));
    }

    @Test
    void aRuleWithAVariableThatIsNotSetFindsNoRow() throws Exception {
        SpeedyAuthContext noUser = denyByDefault()
                .allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", variable("user"))).build();

        JsonNode payload = accepted(noUser, "{\"notes\":\"RUN\"}", "[]", "count", null).path("payload");
        assertEquals(0, payload.get(0).path("totals").path("n").asInt());
    }

    @Test
    void aCallerWithoutAccessToTheEntityGetsNothing() throws Exception {
        assertEquals(403, aggregate(denyByDefault().build(), "{}", "[]", "count", null).getStatus());
        assertEquals(403, aggregate(allowByDefault().deny("no", PermissionType.READ, "Invoice.*").build(),
                "{}", "[]", "count", null).getStatus());
        assertEquals(403, aggregate(denyByDefault().allow("write", PermissionType.CREATE, "Invoice.*").build(),
                "{}", "[]", "count", null).getStatus());
    }

    // ---- fields ----

    @Test
    void aFieldTheCallerMayNotReadCannotBeUsedAnywhere() throws Exception {
        for (SpeedyAuthContext caller : List.of(
                allowByDefault().deny("paid", PermissionType.READ, "Invoice.paid").build(),
                denyByDefault().allow("own", PermissionType.READ, "Invoice.*", fieldEquals("createdBy", "me"))
                        .deny("paid", PermissionType.READ, "Invoice.paid").build(),
                denyByDefault().allow("notes", PermissionType.READ, "Invoice.notes")
                        .allow("discount", PermissionType.READ, "Invoice.discount").build(),
                // A condition on a single field does not grant it: rows cannot be told apart in a sum.
                denyByDefault().allow("notes", PermissionType.READ, "Invoice.notes")
                        .allow("discount", PermissionType.READ, "Invoice.discount")
                        .allow("own", PermissionType.READ, "Invoice.paid", fieldEquals("createdBy", "me")).build())) {
            for (String function : List.of("sum", "avg", "min", "max", "count", "countDistinct")) {
                assertRefused("paid", aggregate(caller, "{\"notes\":\"RUN\"}", "[]", function, "paid"));
            }
            assertRefused("paid", aggregate(caller, "{}", "[{\"field\":\"paid\"}]", "count", null));
            assertRefused("paid", aggregate(caller, "{\"paid\":{\"$gt\":1}}", "[]", "count", null));
            assertRefused("paid", aggregate(caller, "{\"$or\":[{\"notes\":\"RUN\"},{\"paid\":1}]}", "[]", "count", null));
            assertRefused("paid", aggregate(caller, "{\"discount\":\"$paid\"}", "[]", "count", null));

            assertEquals(200, aggregate(caller, "{\"notes\":\"RUN\"}", "[]", "sum", "discount").getStatus());
        }
    }

    /// Such a rule leaves its rows in the list and shows their key only. A sum would include them.
    @Test
    void aRuleThatHidesTheFieldsOfSomeRowsLeavesOnlyKeysAndCounts() throws Exception {
        SpeedyPolicy hide = new SpeedyPolicy("hide", PolicyEffect.DENY, Set.of(PermissionType.READ), "Invoice.*",
                List.of(new QueryCondition(Map.of("createdBy", "other"))));
        for (SpeedyAuthContext caller : List.of(allowByDefault().rule(hide).build(),
                denyByDefault().allow("all", PermissionType.READ, "Invoice.*").rule(hide).build(),
                denyByDefault().allow("own", PermissionType.READ, "Invoice.*", fieldEquals("notes", run)).rule(hide).build())) {
            String keys = "{\"id\":{\"$in\":[\"" + String.join("\",\"", invoices) + "\"]}}";

            assertRefused("paid", aggregate(caller, keys, "[]", "sum", "paid"));
            assertRefused("createdBy", aggregate(caller, keys, "[{\"field\":\"createdBy\"}]", "count", null));
            assertRefused("notes", aggregate(caller, "{\"notes\":\"RUN\"}", "[]", "count", null));
            assertEquals(2, accepted(caller, keys, "[{\"field\":\"id\"}]", "count", null).path("totalCount").asInt());
        }
    }

    // ---- linked entities ----

    @Test
    void aFieldOfALinkedEntityMustBeReadableThereOnEveryRow() throws Exception {
        String byName = "[{\"field\":\"customer.name\"}]";
        PolicyBuilder readsInvoices = denyByDefault().allow("invoices", PermissionType.READ, "Invoice.*");
        assertRefused("name", aggregate(readsInvoices.build(), "{\"notes\":\"RUN\"}", byName, "count", null));
        assertRefused("name", aggregate(readsInvoices.build(), "{\"customer.name\":\"RUN\"}", "[]", "count", null));
        assertRefused("name", aggregate(denyByDefault().allow("invoices", PermissionType.READ, "Invoice.*")
                .allow("some", PermissionType.READ, "Customer.*", fieldEquals("name", run)).build(),
                "{\"notes\":\"RUN\"}", byName, "count", null));

        SpeedyAuthContext readsBoth = denyByDefault().allow("invoices", PermissionType.READ, "Invoice.*")
                .allow("customers", PermissionType.READ, "Customer.name").build();
        assertEquals(run, accepted(readsBoth, "{\"notes\":\"RUN\"}", byName, "count", null)
                .path("payload").get(0).path("group").path("customer").path("name").asText());

        // The path also tells which customer an invoice has.
        assertRefused("customer", aggregate(denyByDefault().allow("notes", PermissionType.READ, "Invoice.notes")
                .allow("customers", PermissionType.READ, "Customer.*").build(), "{\"notes\":\"RUN\"}", byName, "count", null));
    }

    /// The row rule of the caller itself may look at a linked entity they cannot read.
    @Test
    void aRowRuleMayTestALinkedEntity() throws Exception {
        assertEquals(110, total(denyByDefault().allow("theirs", PermissionType.READ, "Invoice.*",
                fieldEquals("customer.name", run)).build(), "paid"));
        JsonNode none = accepted(denyByDefault().allow("theirs", PermissionType.READ, "Invoice.*",
                fieldEquals("customer.name", "nobody")).build(), "{\"notes\":\"RUN\"}", "[]", "count", null);
        assertEquals(0, none.path("payload").get(0).path("totals").path("n").asInt());
    }

    // ---- whatever the policy says ----

    @Test
    void aSensitiveFieldCannotBeUsed() throws Exception {
        for (String field : List.of("amount", "secretField")) {
            MockHttpServletResponse response = send(EVERYTHING, post("/speedy/v1/SensitiveTestEntity/$aggregate")
                    .content("{\"$groupBy\":[{\"field\":\"" + field + "\"}],\"$aggregate\":{\"n\":{\"function\":\"count\"}}}"));
            assertRefused(field, response);
            response = send(EVERYTHING, post("/speedy/v1/SensitiveTestEntity/$aggregate")
                    .content("{\"$aggregate\":{\"n\":{\"function\":\"countDistinct\",\"field\":\"" + field + "\"}}}"));
            assertRefused(field, response);
        }
        assertRefused("sensitiveTestEntity.amount", send(EVERYTHING, post("/speedy/v1/SensitiveFkEntity/$aggregate")
                .content("{\"$aggregate\":{\"n\":{\"function\":\"sum\",\"field\":\"sensitiveTestEntity.amount\"}}}")));
    }

    // ---- helpers ----

    private int total(SpeedyAuthContext caller, String field) throws Exception {
        return accepted(caller, "{\"notes\":\"RUN\"}", "[]", "sum", field).path("payload").get(0).path("totals").path("n").asInt();
    }

    private JsonNode accepted(SpeedyAuthContext caller, String where, String groupBy, String function, String field) throws Exception {
        MockHttpServletResponse response = aggregate(caller, where, groupBy, function, field);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString());
    }

    private MockHttpServletResponse aggregate(SpeedyAuthContext caller, String where, String groupBy, String function,
                                              String field) throws Exception {
        String value = "{\"function\":\"" + function + "\"" + (field == null ? "" : ",\"field\":\"" + field + "\"") + "}";
        return send(caller, post("/speedy/v1/Invoice/$aggregate").content(("{\"$where\":" + where + ",\"$groupBy\":" + groupBy
                + ",\"$aggregate\":{\"n\":" + value + "}}").replace("RUN", run)));
    }

    private static void assertRefused(String field, MockHttpServletResponse response) throws Exception {
        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertEquals("Field '" + field + "' cannot be used in $aggregate",
                CommonUtil.json().readTree(response.getContentAsString()).path("message").asText());
    }

    private String create(String entity, String body) throws Exception {
        MockHttpServletResponse response = send(EVERYTHING, post("/speedy/v1/" + entity + "/$create").content(body));
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return CommonUtil.json().readTree(response.getContentAsString()).path("payload").get(0).path("id").asText();
    }

    private MockHttpServletResponse send(SpeedyAuthContext caller, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .requestAttr(PolicyTestConfiguration.AUTH_CONTEXT_ATTRIBUTE, caller)).andReturn().getResponse();
    }

    private static String digits() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 10_000_000_000L));
    }
}

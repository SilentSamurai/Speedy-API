package com.github.silent.samurai.speedy.bulk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.silent.samurai.speedy.SpeedyFactory;
import com.github.silent.samurai.speedy.TestApplication;
import com.github.silent.samurai.speedy.backend.DefaultQueryProcessor;
import com.github.silent.samurai.speedy.client.test.SpeedyTest;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.repositories.SupplierRepository;
import com.github.silent.samurai.speedy.utils.CommonUtil;
import com.github.silent.samurai.speedy.utils.Speedy;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Rows of one request need not set the same columns, and rows that do are written as one batch.
/// Every row must end up with its own values whichever way it was grouped, and the response must
/// list the keys in request order.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class BulkCreateMixedColumnsTest {

    private static final String CREATED_AT = "2025-03-04T05:06:07Z";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SupplierRepository supplierRepository;

    @Autowired
    private SpeedyFactory speedyFactory;

    private final List<String> createdIds = new ArrayList<>();
    private SpeedyTest speedy;

    @BeforeEach
    void setUp() {
        speedy = SpeedyTest.mockMvc(mvc);
    }

    @AfterEach
    void cleanup() {
        supplierRepository.deleteAllById(createdIds);
    }

    @Test
    void everyRowKeepsItsOwnValues() throws Exception {
        // How a timestamp reads back from a row created on its own is the reference for the batch.
        JsonNode single = fetch(create(List.of(supplier("single", "address", true))).get(0));

        boolean[] hasAddress = {true, true, false, true, false, false};
        List<ObjectNode> rows = new ArrayList<>();
        for (int i = 0; i < hasAddress.length; i++) {
            rows.add(supplier("row-" + i, hasAddress[i] ? "address-" + i : null, i % 2 == 0));
        }

        List<String> ids = create(rows);

        assertEquals(rows.size(), ids.size());
        for (int i = 0; i < rows.size(); i++) {
            JsonNode saved = fetch(ids.get(i));
            assertEquals("row-" + i, saved.path("name").asText(), "keys must come back in request order");
            assertEquals(rows.get(i).path("phoneNo").asText(), saved.path("phoneNo").asText());
            assertEquals(hasAddress[i] ? "address-" + i : null, saved.path("address").asText(null));
            if (i % 2 == 0) {
                assertEquals(single.path("createdAt"), saved.path("createdAt"));
            } else {
                assertTrue(saved.path("createdAt").isNull());
            }
        }
    }

    /// A batch binds its values through a different jOOQ path than a single insert, so each column
    /// type must come out the same either way. Uses the query processor directly, since the entities
    /// covering these types do not accept bulk requests.
    @Test
    void batchedRowsStoreEveryTypeLikeASingleRow() throws Exception {
        ISpeedyConfiguration configuration = speedyFactory.getConfiguration();
        QueryProcessor queryProcessor = new DefaultQueryProcessor(
                configuration.queryBackend(configuration.dataSourcePerReq(), configuration.getDialect()));
        Map<String, Object> values = Map.of(
                "localDateTime", LocalDateTime.of(2025, 3, 4, 5, 6, 7),
                "localDate", LocalDate.of(2025, 3, 4),
                "localTime", LocalTime.of(5, 6, 7),
                "zonedDateTime", ZonedDateTime.of(2025, 3, 4, 5, 6, 7, 0, ZoneOffset.UTC),
                "booleanValue", true,
                "doubleValue", 1.5);
        assertBatchMatchesSingle(queryProcessor, "ValueTestEntity", values);
        assertBatchMatchesSingle(queryProcessor, "PkUuidTest", Map.of("name", "batched", "description", "uuid key"));
    }

    private void assertBatchMatchesSingle(QueryProcessor queryProcessor, String entityName, Map<String, Object> values)
            throws Exception {
        EntityMetadata metadata = speedyFactory.getMetaModel().findEntityMetadata(entityName);
        SpeedyEntity single = queryProcessor.create(List.of(row(metadata, values))).get(0);
        List<SpeedyEntity> batched = queryProcessor.create(List.of(row(metadata, values), row(metadata, values)));
        try {
            assertEquals(2, batched.size(), "both rows of " + entityName + " must be found again by key");
            for (String field : values.keySet()) {
                for (SpeedyEntity saved : batched) {
                    assertEquals(single.get(metadata.field(field)).toString(), saved.get(metadata.field(field)).toString(),
                            entityName + "." + field);
                }
            }
        } finally {
            queryProcessor.delete(Stream.concat(Stream.of(single), batched.stream())
                    .map(SpeedyEntityUtil::toEntityKey).toList());
        }
    }

    private static SpeedyEntity row(EntityMetadata metadata, Map<String, Object> values) throws Exception {
        SpeedyEntity row = new SpeedyEntity(metadata);
        for (Map.Entry<String, Object> value : values.entrySet()) {
            row.put(metadata.field(value.getKey()), Speedy.from(value.getValue()));
        }
        return row;
    }

    private static ObjectNode supplier(String name, String address, boolean withTimestamp) {
        ObjectNode row = CommonUtil.json().createObjectNode()
                .put("name", name)
                .put("email", name + "@example.com")
                .put("phoneNo", phoneNumber())
                .put("altPhoneNo", phoneNumber());
        if (address != null) {
            row.put("address", address);
        }
        if (withTimestamp) {
            row.put("createdAt", CREATED_AT);
        }
        return row;
    }

    private static String phoneNumber() {
        return "+91-" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
    }

    private List<String> create(List<ObjectNode> rows) throws Exception {
        String body = speedy.createMany("Supplier", rows).expectOk().responseBody();
        List<String> ids = new ArrayList<>();
        CommonUtil.json().readTree(body).path("payload").forEach(key -> ids.add(key.path("id").asText()));
        createdIds.addAll(ids);
        return ids;
    }

    private JsonNode fetch(String id) throws Exception {
        String body = speedy.get("Supplier").key("id", id).execute().expectOk().responseBody();
        return CommonUtil.json().readTree(body).path("payload").get(0);
    }
}

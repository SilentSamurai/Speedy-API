package com.github.silent.samurai.speedy.query;

import com.github.silent.samurai.speedy.TestApplication;
import org.junit.jupiter.api.Test;
import org.openapitools.client.ApiClient;
import org.openapitools.client.api.DocumentApi;
import org.openapitools.client.model.AggregateGroupBy;
import org.openapitools.client.model.AggregateRequest;
import org.openapitools.client.model.AggregateRequestPage;
import org.openapitools.client.model.AggregateValue;
import org.openapitools.client.model.CreateDocumentRequest;
import org.openapitools.client.model.DocumentAggregateResponse;
import org.openapitools.client.model.DocumentAggregateRow;
import org.openapitools.client.model.DocumentKey;
import org.openapitools.client.model.SortDirection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/// The client that the OpenAPI generator makes from {@code api-docs.json}. It sends null for everything
/// that was not set.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class AggregateGeneratedClientTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void theGeneratedClientReadsGroups() {
        DocumentApi api = new DocumentApi(new ApiClient(new RestTemplate(new MockMvcClientHttpRequestFactory(mvc))));
        String title = "generated-" + UUID.randomUUID();
        List<DocumentKey> documents = Stream.of("anna", "anna", "ben")
                .map(owner -> new CreateDocumentRequest().title(title).owner(owner))
                .map(document -> api.bulkCreateDocument(List.of(document)).getPayload().get(0))
                .toList();

        DocumentAggregateResponse response = api.aggregateDocument(new AggregateRequest()
                .where(Map.of("title", title))
                .groupBy(List.of(new AggregateGroupBy().field("owner")))
                .aggregate(Map.of(
                        "documents", new AggregateValue().function(AggregateValue.FunctionEnum.COUNT),
                        "titles", new AggregateValue().function(AggregateValue.FunctionEnum.COUNTDISTINCT).field("title")))
                .having(Map.of("documents", Map.of("$gt", 0)))
                .orderBy(Map.of("documents", SortDirection.DESC))
                .page(new AggregateRequestPage().size(1)));
        documents.forEach(document -> api.bulkDeleteDocument(List.of(document)));

        assertEquals(2L, response.getTotalCount());
        assertEquals(2L, response.getTotalPages());
        DocumentAggregateRow row = response.getPayload().get(0);
        assertEquals("anna", row.getGroup().getOwner());
        assertNull(row.getGroup().getTitle());
        Map<String, BigDecimal> totals = row.getTotals();
        assertEquals(new BigDecimal("2"), totals.get("documents"));
        assertEquals(new BigDecimal("1"), totals.get("titles"));
    }
}

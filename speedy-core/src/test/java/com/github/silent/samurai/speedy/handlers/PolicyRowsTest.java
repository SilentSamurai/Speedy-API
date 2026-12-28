package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.models.SpeedyText;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.github.silent.samurai.speedy.policy.PolicyConditions.fieldEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class PolicyRowsTest {

    private final QueryProcessor database = mock(QueryProcessor.class);

    private EntityMetadata category;
    private EntityMetadata product;
    private FieldMetadata link;

    @BeforeEach
    void setUp() throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder categories = builder.entity("Category");
        categories.keyField("id", "ID", ColumnType.VARCHAR);
        categories.field("name", "NAME", ColumnType.VARCHAR);
        EntityBuilder products = builder.entity("Product");
        products.keyField("id", "ID", ColumnType.VARCHAR);
        products.field("name", "NAME", ColumnType.VARCHAR);
        products.field("category", "CATEGORY_ID", ColumnType.VARCHAR)
                .associateWith(categories.keyFields().iterator().next());
        MetaModel model = builder.build();
        category = model.findEntityMetadata("Category");
        product = model.findEntityMetadata("Product");
        link = product.field("category");
    }

    /// One look at the database for all rows, however many there are.
    @Test
    void linkedRowsAreLoadedTogether() throws Exception {
        SpeedyEntity tools = category("c1", "Tools");
        SpeedyEntity toys = category("c2", "Toys");
        stored(Map.of(new SpeedyText("c1"), tools, new SpeedyText("c2"), toys));
        List<SpeedyEntity> rows = List.of(product(key("c1")), product(key("c2")), product(key("c1")));

        PolicyRows policyRows = PolicyRows.load(contextWithRuleOn("category.name"), PermissionType.UPDATE, rows);

        assertSame(tools, policyRows.of(rows.get(0)).get(link));
        assertSame(toys, policyRows.of(rows.get(1)).get(link));
        assertSame(tools, policyRows.of(rows.get(2)).get(link));
        verify(database).fetchLinked(link, Set.of(new SpeedyText("c1"), new SpeedyText("c2")));
        verifyNoMoreInteractions(database);
    }

    /// The row itself is what gets written or returned, so it must not change.
    @Test
    void theRowItselfStaysAsItIs() throws Exception {
        stored(Map.of(new SpeedyText("c1"), category("c1", "Tools")));
        SpeedyEntity submitted = category("c1", "what the caller claims");
        SpeedyEntity row = product(submitted);

        SpeedyEntity policyRow = PolicyRows.load(contextWithRuleOn("category.name"), PermissionType.UPDATE, List.of(row))
                .of(row);

        assertSame(submitted, row.get(link));
        assertEquals("Tools", policyRow.get(link).asObject().get("name").asText());
        assertEquals("Hammer", policyRow.get("name").asText());
    }

    /// If it stayed, a rule would be decided on the name the caller made up.
    @Test
    void aSubmittedRowThatIsNotStoredCountsAsNoRow() throws Exception {
        stored(Map.of());
        SpeedyEntity unknown = product(category("c9", "made up"));
        SpeedyEntity withoutKey = new SpeedyEntity(category);
        withoutKey.put("name", new SpeedyText("made up"));
        SpeedyEntity incomplete = product(withoutKey);

        PolicyRows policyRows = PolicyRows.load(contextWithRuleOn("category.name"), PermissionType.UPDATE,
                List.of(unknown, incomplete));

        assertTrue(policyRows.of(unknown).get(link).isNull());
        assertTrue(policyRows.of(incomplete).get(link).isNull());
    }

    @Test
    void aRowWithoutALinkNeedsNoLookup() throws Exception {
        SpeedyEntity unlinked = product(SpeedyNull.SPEEDY_NULL);
        SpeedyEntity notSubmitted = new SpeedyEntity(product);

        PolicyRows policyRows = PolicyRows.load(contextWithRuleOn("category.name"), PermissionType.UPDATE,
                List.of(unlinked, notSubmitted));

        assertTrue(policyRows.of(unlinked).get(link).isNull());
        assertFalse(policyRows.of(notSubmitted).has(link));
        verifyNoInteractions(database);
    }

    @Test
    void nothingIsLoadedIfNoRuleNeedsIt() throws Exception {
        SpeedyEntity row = product(key("c1"));

        assertSame(row, PolicyRows.load(contextWithRuleOn("name"), PermissionType.UPDATE, List.of(row)).of(row));
        assertSame(row, PolicyRows.load(contextWithRuleOn("category"), PermissionType.UPDATE, List.of(row)).of(row));
        assertSame(row, PolicyRows.load(contextWithRuleOn("category.name"), PermissionType.DELETE, List.of(row)).of(row));
        verifyNoInteractions(database);
    }

    private void stored(Map<SpeedyValue, SpeedyEntity> rows) throws Exception {
        when(database.fetchLinked(eq(link), anyCollection()))
                .thenReturn(rows);
    }

    private SpeedyContext contextWithRuleOn(String field) {
        return new SpeedyContext()
                .put(QueryProcessor.class, database)
                .put(PolicyEngine.class, new PolicyEngine(PolicyBuilder.denyByDefault()
                        .allow("update", PermissionType.UPDATE, "Product.*", fieldEquals(field, "Tools"))
                        .build()));
    }

    private SpeedyEntity product(SpeedyValue linked) throws Exception {
        SpeedyEntity row = new SpeedyEntity(product);
        row.put("id", new SpeedyText("p1"));
        row.put("name", new SpeedyText("Hammer"));
        row.put("category", linked);
        return row;
    }

    private SpeedyEntity key(String id) throws Exception {
        SpeedyEntity row = new SpeedyEntity(category);
        row.put("id", new SpeedyText(id));
        return row;
    }

    private SpeedyEntity category(String id, String name) throws Exception {
        SpeedyEntity row = key(id);
        row.put("name", new SpeedyText(name));
        return row;
    }
}

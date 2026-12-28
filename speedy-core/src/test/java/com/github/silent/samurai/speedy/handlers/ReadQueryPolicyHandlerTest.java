package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.policy.PolicyBuilder;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.policy.model.PolicyDocument;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.policy.model.SpeedyPolicy;
import com.github.silent.samurai.speedy.serialization.MapStructureReader;
import com.github.silent.samurai.speedy.serialization.StructureToQuery;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReadQueryPolicyHandlerTest {

    @Test
    void associatedFilterUsesTheAssociatedEntityPolicy() {
        EntityMetadata category = metadata("Category");
        FieldMetadata categoryName = mock(FieldMetadata.class);
        when(categoryName.getEntityMetadata()).thenReturn(category);
        when(categoryName.getOutputPropertyName()).thenReturn("name");

        SpeedyContext context = contextFor(categoryName, policy("Product.*"));

        assertThrows(BadRequestException.class, () -> new ReadQueryPolicyHandler().process(context));
    }

    @Test
    void associatedFilterIsAllowedWhenItsEntityFieldIsGranted() {
        EntityMetadata category = metadata("Category");
        FieldMetadata categoryName = mock(FieldMetadata.class);
        when(categoryName.getEntityMetadata()).thenReturn(category);
        when(categoryName.getOutputPropertyName()).thenReturn("name");

        SpeedyContext context = contextFor(categoryName, policy("Product.*", "Category.name"));

        assertDoesNotThrow(() -> new ReadQueryPolicyHandler().process(context));
    }

    /// A Deny on whole rows hides every field of the rows it matches. Using one of those fields in a
    /// filter or sort would tell the caller what the hidden rows hold.
    @Test
    void aFieldHiddenOnSomeRowsCannotBeUsed() {
        SpeedyPolicy[] rules = {allow("Product.*"), denyRows("Product.*")};

        assertRefused("name", where(Map.of("name", "Hammer")), rules);
        assertRefused("name", where(Map.of("name", Map.of("$matches", "H*"))), rules);
        assertRefused("name", where(Map.of("$or", List.of(Map.of("id", "p1"), Map.of("name", "Hammer")))), rules);
        assertRefused("name", orderBy("name"), rules);
        // Only the right-hand side is hidden here: the key on the left may be used.
        assertRefused("description", where(Map.of("id", "$description")), rules);
    }

    /// The key of every row is in the response, hidden or not, so using it discloses nothing more.
    @Test
    void theKeyOfTheQueriedEntityStaysUsableWhenSomeRowsAreHidden() {
        SpeedyPolicy[] rules = {allow("Product.*"), denyRows("Product.*")};

        assertAccepted(where(Map.of("id", "p1")), rules);
        assertAccepted(where(Map.of("id", Map.of("$in", List.of("p1", "p2")))), rules);
        assertAccepted(orderBy("id"), rules);
    }

    /// A key may be an association, as in a composite key. It is in the response of every row too.
    @Test
    void aKeyThatIsAnAssociationStaysUsableWhenSomeRowsAreHidden() {
        SpeedyPolicy[] rules = {allow("Rating.*"), denyRows("Rating.*", "text"), allow("Product.*")};

        assertDoesNotThrow(() -> processOn("Rating", where(Map.of("product.id", "p1")), rules));
        assertDoesNotThrow(() -> processOn("Rating", orderBy("product.id"), rules));
        assertThrows(BadRequestException.class,
                () -> processOn("Rating", where(Map.of("product.id", "p1")), allow("Rating.text"), allow("Product.*")));
    }

    /// The exception for keys covers hidden rows only. A key nobody granted, or one denied outright,
    /// is refused as any other field is.
    @Test
    void aKeyThatIsNotGrantedIsStillRefused() {
        assertRefused("id", where(Map.of("id", "p1")), allow("Product.name"));
        assertRefused("id", where(Map.of("id", "p1")), allow("Product.name"), denyRows("Product.*"));
        assertRefused("id", where(Map.of("id", "p1")), allow("Product.*"), deny("Product.id"), denyRows("Product.*"));
        assertRefused("id", orderBy("id"), allow("Product.name"));
    }

    @Test
    void aFieldOfAnAssociatedEntityHiddenOnSomeRowsCannotBeUsed() {
        SpeedyPolicy[] rules = {allow("Product.*"), allow("Category.*"), denyRows("Category.*")};

        assertRefused("name", where(Map.of("category.name", "Tools")), rules);
        assertRefused("name", orderBy("category.name"), rules);
        assertAccepted(where(Map.of("name", "Hammer")), rules);
    }

    /// The row shows the key of what it points to, also when that entity hides its other fields.
    @Test
    void theKeyOfAnAssociatedEntityStaysUsableWhenSomeOfItsRowsAreHidden() {
        SpeedyPolicy[] rules = {allow("Product.*"), allow("Category.*"), denyRows("Category.*")};

        assertAccepted(where(Map.of("category.id", "c1")), rules);
        assertAccepted(orderBy("category.id"), rules);
        assertRefused("id", where(Map.of("category.id", "c1")), allow("Product.*"), denyRows("Category.*"));
    }

    /// A path such as {@code category.name} reads the association on the queried row before it reads
    /// anything on the other entity, so it says which category the row has.
    @Test
    void aPathThroughAnUnreadableAssociationCannotBeUsed() {
        for (SpeedyPolicy[] rules : List.of(
                new SpeedyPolicy[]{allow("Product.*"), deny("Product.category"), allow("Category.*")},
                new SpeedyPolicy[]{allow("Product.name"), allow("Category.*")})) {
            assertRefused("category", where(Map.of("category.id", "c1")), rules);
            assertRefused("category", where(Map.of("category.name", "Tools")), rules);
            assertRefused("category", orderBy("category.id"), rules);
            assertRefused("category", orderBy("category.name"), rules);
            assertRefused("category", where(Map.of("name", "$category.name")), rules);
        }
    }

    @Test
    void aPathThroughAReadableAssociationIsAccepted() {
        SpeedyPolicy[] rules = {allow("Product.name"), allow("Product.category"), allow("Category.*")};

        assertAccepted(where(Map.of("category.id", "c1")), rules);
        assertAccepted(where(Map.of("name", "$category.name")), rules);
        assertAccepted(orderBy("category.name"), rules);
    }

    /// A rule decides on what was loaded, so what it tests has to be loaded, selected or not. The
    /// response still has the selected fields only.
    @Test
    void whatARuleTestsIsLoadedAlthoughItIsNotSelected() throws Exception {
        Map<String, Object> body = Map.of("$select", List.of("description"));

        SpeedyQuery ownField = process("Product", body, allow("Product.*"), denyRows("Product.*"));
        assertEquals(Set.of("description", "name"), ownField.getSelect());
        assertEquals(Set.of("description"), ownField.getResponseSelect());

        SpeedyQuery linkedField = process("Product", body, allow("Product.*"), denyRows("Product.*", "category.name"));
        assertEquals(Set.of("description", "category"), linkedField.getSelect());
        assertEquals(Set.of("description"), linkedField.getResponseSelect());

        SpeedyQuery noCondition = process("Product", body, allow("Product.*"));
        assertEquals(Set.of("description"), noCondition.getSelect());
        assertEquals(Set.of("description"), noCondition.getResponseSelect());

        SpeedyQuery everything = process("Product", Map.of(), allow("Product.*"), denyRows("Product.*"));
        assertEquals(Set.of(), everything.getSelect());
        assertEquals(Set.of(), everything.getResponseSelect());
    }

    /// A filter that starts with {@code $or} lists alternatives. The rule about rows is not one of them.
    @Test
    void aRowRuleAppliesOnTopOfAFilterThatStartsWithOr() throws Exception {
        SpeedyPolicy[] rules = {allow("Product.description"), allowRows("Product.*")};

        for (String operator : List.of("$or", "$and")) {
            BooleanCondition where = process("Product", where(Map.of(operator,
                    List.of(Map.of("description", "red"), Map.of("description", "blue")))), rules).getWhere();

            assertEquals(ConditionOperator.AND, where.getOperator());
            BinaryCondition rowRule = (BinaryCondition) where.getConditions().get(where.getConditions().size() - 1);
            assertEquals("name", rowRule.getField().getFieldMetadata().getOutputPropertyName());
        }
    }

    private static Map<String, Object> where(Map<String, Object> condition) {
        return Map.of("$where", condition);
    }

    private static Map<String, Object> orderBy(String field) {
        return Map.of("$orderBy", Map.of(field, "asc"));
    }

    private static SpeedyPolicy allow(String resource) {
        return new SpeedyPolicy("allow-" + resource, PolicyEffect.ALLOW, Set.of(PermissionType.READ), resource, List.of());
    }

    private static SpeedyPolicy deny(String resource) {
        return new SpeedyPolicy("deny-" + resource, PolicyEffect.DENY, Set.of(PermissionType.READ), resource, List.of());
    }

    private static SpeedyPolicy denyRows(String resource) {
        return denyRows(resource, "name");
    }

    private static SpeedyPolicy denyRows(String resource, String field) {
        return new SpeedyPolicy("deny-rows-" + resource, PolicyEffect.DENY, Set.of(PermissionType.READ), resource,
                List.of(new QueryCondition(Map.of(field, "secret"))));
    }

    private static SpeedyPolicy allowRows(String resource) {
        return new SpeedyPolicy("allow-rows-" + resource, PolicyEffect.ALLOW, Set.of(PermissionType.READ), resource,
                List.of(new QueryCondition(Map.of("name", "mine"))));
    }

    private static void assertRefused(String field, Map<String, Object> body, SpeedyPolicy... rules) {
        BadRequestException refusal = assertThrows(BadRequestException.class, () -> processOn("Product", body, rules),
                () -> body + " was accepted");
        assertEquals("Field '" + field + "' cannot be used in a filter or sort", refusal.getMessage());
    }

    private static void assertAccepted(Map<String, Object> body, SpeedyPolicy... rules) {
        assertDoesNotThrow(() -> processOn("Product", body, rules));
    }

    private static void processOn(String entity, Map<String, Object> body, SpeedyPolicy... rules) throws Exception {
        process(entity, body, rules);
    }

    private static SpeedyQuery process(String entity, Map<String, Object> body, SpeedyPolicy... rules)
            throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder category = builder.entity("Category");
        category.keyField("id", "ID", ColumnType.VARCHAR);
        category.field("name", "NAME", ColumnType.VARCHAR);
        EntityBuilder product = builder.entity("Product");
        product.keyField("id", "ID", ColumnType.VARCHAR);
        product.field("name", "NAME", ColumnType.VARCHAR);
        product.field("description", "DESCRIPTION", ColumnType.VARCHAR);
        product.field("category", "CATEGORY_ID", ColumnType.VARCHAR)
                .associateWith(category.keyFields().iterator().next());
        EntityBuilder rating = builder.entity("Rating");
        rating.keyField("product", "PRODUCT_ID", ColumnType.VARCHAR)
                .associateWith(product.keyFields().iterator().next());
        rating.field("text", "TEXT", ColumnType.VARCHAR);
        MetaModel metaModel = builder.build();

        SpeedyQuery query = new StructureToQuery().parse(
                metaModel.findEntityMetadata(entity), new MapStructureReader(body), 100, 20);
        PolicyDocument document = new PolicyDocument(PolicyEffect.DENY, List.of(rules));
        new ReadQueryPolicyHandler().process(new SpeedyContext()
                .put(PolicyEngine.class, new PolicyEngine(PolicyBuilder.from(document).build()))
                .put(SpeedyBody.class, query));
        return query;
    }

    private static EntityMetadata metadata(String name) {
        EntityMetadata metadata = mock(EntityMetadata.class);
        when(metadata.getName()).thenReturn(name);
        return metadata;
    }

    private static SpeedyContext contextFor(FieldMetadata field, PolicyEngine policyEngine) {
        QueryField queryField = mock(QueryField.class);
        when(queryField.getMetadataForParsing()).thenReturn(field);
        BinaryCondition condition = mock(BinaryCondition.class);
        when(condition.getField()).thenReturn(queryField);

        BooleanCondition where = mock(BooleanCondition.class);
        when(where.getConditions()).thenReturn(List.of(condition));
        SpeedyQuery query = mock(SpeedyQuery.class);
        EntityMetadata product = metadata("Product");
        when(query.getFrom()).thenReturn(product);
        when(query.getWhere()).thenReturn(where);
        when(query.getOrderByList()).thenReturn(List.of());

        return new SpeedyContext()
                .put(PolicyEngine.class, policyEngine)
                .put(SpeedyBody.class, query);
    }

    private static PolicyEngine policy(String... resources) {
        List<SpeedyPolicy> allows = java.util.Arrays.stream(resources)
                .map(resource -> new SpeedyPolicy("allow-" + resource, PolicyEffect.ALLOW,
                        Set.of(PermissionType.READ), resource, List.of()))
                .toList();
        return new PolicyEngine(PolicyBuilder.from(new PolicyDocument(PolicyEffect.DENY, allows)).build());
    }
}

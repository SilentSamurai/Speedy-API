package com.github.silent.samurai.speedy.policy;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.NotFoundException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.models.SpeedyText;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.policy.model.PolicyDocument;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.policy.model.SpeedyPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyEngineTest {

    private static EntityMetadata employeeMetadata() throws NotFoundException {
        EntityBuilder entity = MetadataBuilder.builder().entity("Employee");
        entity.keyField("id", "ID", ColumnType.UUID).shouldGenerateKey(true);
        entity.field("ownerId", "OWNER_ID", ColumnType.VARCHAR);
        entity.field("name", "NAME", ColumnType.VARCHAR);
        entity.field("salary", "SALARY", ColumnType.INTEGER);
        return entity.build();
    }

    private static SpeedyEntity rowWithOwner(EntityMetadata entityMetadata, String ownerId) throws NotFoundException {
        SpeedyEntity row = new SpeedyEntity(entityMetadata);
        row.put(entityMetadata.getField("ownerId"), new SpeedyText(ownerId));
        return row;
    }

    private static PolicyEngine engineOf(PolicyEffect defaultEffect, SpeedyPolicy... rules) {
        PolicyDocument document = new PolicyDocument(defaultEffect, List.of(rules));
        return new PolicyEngine(PolicyBuilder.from(document).principalId("u1").build());
    }

    @Test
    void rbacAllow_grantsOnlyTheNamedField() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata salary = employee.getField("salary");
        FieldMetadata name = employee.getField("name");

        SpeedyPolicy allowSalary = new SpeedyPolicy("allow-salary", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.salary", List.of());
        PolicyEngine engine = engineOf(PolicyEffect.DENY, allowSalary);

        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, salary), null) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
    }

    @Test
    void denyOverridesAllow_forTheSameFieldAndAction() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");

        SpeedyPolicy allow = new SpeedyPolicy("allow-name", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.*", List.of());
        SpeedyPolicy deny = new SpeedyPolicy("deny-name", PolicyEffect.DENY,
                Set.of(PermissionType.READ), "Employee.name", List.of());

        assertFalse(engineOf(PolicyEffect.ALLOW, allow, deny).isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
        assertFalse(engineOf(PolicyEffect.ALLOW, deny, allow).isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
    }

    @Test
    void defaultEffect_appliesWhenNoRuleMatches() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");

        assertTrue(engineOf(PolicyEffect.ALLOW).isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
        assertFalse(engineOf(PolicyEffect.DENY).isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
    }

    @Test
    void replacePermission_isDistinctFromUpdatePermission() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");
        SpeedyPolicy allowReplace = new SpeedyPolicy("allow-replace", PolicyEffect.ALLOW,
                Set.of(PermissionType.REPLACE), "Employee.name", List.of());
        PolicyEngine engine = engineOf(PolicyEffect.DENY, allowReplace);

        assertEquals(PolicyEffect.ALLOW,
                engine.isAuthorized(PermissionType.REPLACE, PolicyTarget.field(employee, name), null));
        assertEquals(PolicyEffect.DENY,
                engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.field(employee, name), null));
    }

    @Test
    void nullDefaultEffect_failsClosed() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");
        PolicyEngine engine = engineOf(null);

        assertEquals(PolicyEffect.DENY, new PolicyDocument(null, List.of()).defaultEffect());
        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
    }

    @Test
    void abacFieldEquals_grantsOwnRowOnly() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");

        SpeedyPolicy ownsRecord = new SpeedyPolicy("user-owns-record", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ, PermissionType.UPDATE),
                "Employee.*",
                List.of(new QueryCondition(Map.of("ownerId", "${principal.id}"))));
        PolicyEngine engine = engineOf(PolicyEffect.DENY, ownsRecord);

        SpeedyEntity ownRow = rowWithOwner(employee, "u1");
        SpeedyEntity otherRow = rowWithOwner(employee, "u2");

        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), ownRow) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), otherRow) == PolicyEffect.ALLOW);
        assertTrue(engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.field(employee, name), ownRow) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.field(employee, name), otherRow) == PolicyEffect.ALLOW);
    }

    @Test
    void abacFieldEquals_literalOperand() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");

        SpeedyPolicy onlyTeamA = new SpeedyPolicy("only-team-a", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.*",
                List.of(new QueryCondition(Map.of("ownerId", "team-a"))));
        PolicyEngine engine = engineOf(PolicyEffect.DENY, onlyTeamA);

        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), rowWithOwner(employee, "team-a")) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), rowWithOwner(employee, "team-b")) == PolicyEffect.ALLOW);
    }

    @Test
    void queryTime_conditionalAllowDoesNotGrantVisibility() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata name = employee.getField("name");
        FieldMetadata salary = employee.getField("salary");

        SpeedyPolicy ownsRecord = new SpeedyPolicy("user-owns-record", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.*",
                List.of(new QueryCondition(Map.of("ownerId", "${principal.id}"))));
        SpeedyPolicy allowSalaryUnconditional = new SpeedyPolicy("hr-can-read-salaries", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.salary", List.of());
        PolicyEngine engine = engineOf(PolicyEffect.DENY, ownsRecord, allowSalaryUnconditional);

        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), null) == PolicyEffect.ALLOW);
        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, salary), null) == PolicyEffect.ALLOW);
    }

    /// A Deny on whole rows hides every field of some rows, so no field is readable on all of them.
    /// Which rows those are depends on data no query-time check has, so the answer must be Deny.
    @Test
    void queryTime_conditionalWholeEntityDenyMakesEveryFieldUnreadable() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        PolicyTarget name = PolicyTarget.field(employee, employee.getField("name"));
        SpeedyPolicy readAll = new SpeedyPolicy("read-all", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.*", List.of());

        for (String selector : List.of("Employee", "Employee.*")) {
            SpeedyPolicy hideRows = new SpeedyPolicy("hide-rows", PolicyEffect.DENY,
                    Set.of(PermissionType.READ), selector,
                    List.of(new QueryCondition(Map.of("ownerId", "secret"))));

            for (PolicyEngine engine : List.of(
                    engineOf(PolicyEffect.DENY, readAll, hideRows),
                    engineOf(PolicyEffect.DENY, hideRows, readAll),
                    engineOf(PolicyEffect.ALLOW, hideRows))) {
                assertEquals(PolicyEffect.DENY, engine.isAuthorized(PermissionType.READ, name, null), selector);
                assertEquals(PolicyEffect.DENY, engine.isAuthorized(PermissionType.READ, name), selector);
                // With a row in hand the condition decides, as before.
                assertEquals(PolicyEffect.DENY,
                        engine.isAuthorized(PermissionType.READ, name, rowWithOwner(employee, "secret")), selector);
                assertEquals(PolicyEffect.ALLOW,
                        engine.isAuthorized(PermissionType.READ, name, rowWithOwner(employee, "open")), selector);
            }
        }
    }

    /// Field-level READ visibility never depends on a row, so a condition on a field-specific Deny
    /// leaves it without effect, with or without a row.
    @Test
    void queryTime_conditionalFieldDenyStaysWithoutEffect() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        PolicyTarget name = PolicyTarget.field(employee, employee.getField("name"));
        PolicyEngine engine = engineOf(PolicyEffect.DENY,
                new SpeedyPolicy("read-all", PolicyEffect.ALLOW,
                        Set.of(PermissionType.READ), "Employee.*", List.of()),
                new SpeedyPolicy("hide-name", PolicyEffect.DENY,
                        Set.of(PermissionType.READ), "Employee.name",
                        List.of(new QueryCondition(Map.of("ownerId", "secret")))));

        assertEquals(PolicyEffect.ALLOW, engine.isAuthorized(PermissionType.READ, name, null));
        assertEquals(PolicyEffect.ALLOW,
                engine.isAuthorized(PermissionType.READ, name, rowWithOwner(employee, "secret")));
    }

    /// Writes are decided again once the stored row is loaded, so without a row a conditional Deny
    /// must not refuse them. The entity gate defers in the same way, for READ too.
    @Test
    void queryTime_conditionalWholeEntityDenyOnlyAffectsReadsOfAField() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        Set<PermissionType> all = Set.of(PermissionType.READ, PermissionType.CREATE, PermissionType.UPDATE,
                PermissionType.REPLACE, PermissionType.DELETE);
        PolicyEngine engine = engineOf(PolicyEffect.DENY,
                new SpeedyPolicy("allow-all", PolicyEffect.ALLOW, all, "Employee.*", List.of()),
                new SpeedyPolicy("deny-rows", PolicyEffect.DENY, all, "Employee.*",
                        List.of(new QueryCondition(Map.of("ownerId", "secret")))));

        for (PermissionType action : all) {
            assertEquals(PolicyEffect.ALLOW, engine.isAuthorized(action, PolicyTarget.entity(employee)), action.name());
            assertEquals(PolicyEffect.ALLOW,
                    engine.isAuthorized(action, PolicyTarget.entity(employee), null), action.name());
            assertEquals(action == PermissionType.READ ? PolicyEffect.DENY : PolicyEffect.ALLOW,
                    engine.isAuthorized(action, PolicyTarget.field(employee, employee.getField("name")), null),
                    action.name());
        }
    }

    /// Product and Category both have a name. A rule on `category.name` is about the category's.
    @Test
    void linkedField_isReadFromTheLinkedRow() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity hammer = product(model, "Hammer", category(model, "c1", "Tools"));

        assertTrue(allowsUpdate(hammer, Map.of("category.name", "Tools")));
        assertFalse(allowsUpdate(hammer, Map.of("category.name", "Hammer")));
        assertTrue(allowsUpdate(hammer, Map.of("category.id", "c1")));
        assertFalse(allowsUpdate(hammer, Map.of("category.id", "p1")));

        assertFalse(allowsUpdate(hammer, Map.of("name", "$category.name")));
        assertTrue(allowsUpdate(product(model, "Tools", category(model, "c1", "Tools")),
                Map.of("name", "$category.name")));
    }

    /// The association itself stands for the key of the linked row, as it does in a query.
    @Test
    void association_isComparedByItsForeignKey() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity hammer = product(model, "Hammer", category(model, "c1", "Tools"));
        SpeedyEntity unlinked = product(model, "Nail", SpeedyNull.SPEEDY_NULL);

        assertTrue(allowsUpdate(hammer, Map.of("category", "c1")));
        assertFalse(allowsUpdate(hammer, Map.of("category", "c2")));
        assertFalse(allowsUpdate(unlinked, Map.of("category", "c1")));
        assertTrue(allowsUpdate(unlinked, Map.of("category", "$isnull")));
        assertFalse(allowsUpdate(hammer, Map.of("category", "$isnull")));
    }

    @Test
    void linkedField_isEmptyWithoutALinkedRow() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity unlinked = product(model, "Nail", SpeedyNull.SPEEDY_NULL);

        assertTrue(allowsUpdate(unlinked, Map.of("category.name", "$isnull")));
        assertFalse(allowsUpdate(unlinked, Map.of("category.name", "$isnotnull")));
        assertFalse(allowsUpdate(unlinked, Map.of("category.name", "Nail")));
        for (String operator : List.of("$gt", "$gte", "$lt", "$lte")) {
            assertFalse(allowsUpdate(unlinked, Map.of("category.name", Map.of(operator, "Nail"))), operator);
            assertFalse(allowsUpdate(unlinked, Map.of("name", Map.of(operator, "$category.name"))), operator);
        }
        assertFalse(allowsUpdate(unlinked, Map.of("category.name", Map.of("$between", List.of("A", "Z")))));
        assertFalse(allowsUpdate(unlinked, Map.of("category.name", Map.of("$matches", "*"))));
    }

    /// An answer here would have to be a guess, and none is safe for both an Allow and a Deny.
    @Test
    void linkedField_isNeverGuessedIfTheLinkedRowWasNotLoaded() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity keyOnly = new SpeedyEntity(model.findEntityMetadata("Category"));
        keyOnly.put("id", new SpeedyText("c1"));
        SpeedyEntity hammer = product(model, "Hammer", keyOnly);

        assertThrows(IllegalStateException.class, () -> allowsUpdate(hammer, Map.of("category.name", "Tools")));
        assertTrue(allowsUpdate(hammer, Map.of("category.id", "c1")));
    }

    /// What has to be loaded before rows are decided about: only what a condition can still change.
    @Test
    void rowConditionFields_areThoseOfConditionsThatDecideAboutRows() throws NotFoundException {
        EntityMetadata product = productsInCategories().findEntityMetadata("Product");
        PolicyEngine engine = engineOf(PolicyEffect.DENY,
                conditional(PolicyEffect.DENY, PermissionType.READ, "Product.*", Map.of("category.name", "$name")),
                conditional(PolicyEffect.ALLOW, PermissionType.READ, "Product.name", Map.of("id", "p1")),
                conditional(PolicyEffect.ALLOW, PermissionType.READ, "Product.*", Map.of("unknown", "x")),
                conditional(PolicyEffect.ALLOW, PermissionType.READ, "Category.*", Map.of("id", "c1")),
                conditional(PolicyEffect.ALLOW, PermissionType.UPDATE, "Product.name", Map.of("category.id", "c1")));

        assertEquals(List.of("category.name", "name"), paths(engine.rowConditionFields(product, PermissionType.READ)));
        assertEquals(List.of("category.id"), paths(engine.rowConditionFields(product, PermissionType.UPDATE)));
        assertEquals(List.of(), paths(engine.rowConditionFields(product, PermissionType.DELETE)));
    }

    /// For a query that applies {@link PolicyEngine#rowVisibilityConditions}: the rows it sees are those a
    /// conditional Allow grants with all their fields, but also those a conditional Deny hides the fields of.
    @Test
    void readableOnVisibleRows_countsConditionalRulesOnWholeRows() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        Map<String, Object> own = Map.of("ownerId", "u1");
        SpeedyPolicy allowOwn = conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.*", own);
        SpeedyPolicy denyOwn = conditional(PolicyEffect.DENY, PermissionType.READ, "Employee.*", own);
        SpeedyPolicy allowOwnSalary = conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.salary", own);
        SpeedyPolicy updateOwn = conditional(PolicyEffect.ALLOW, PermissionType.UPDATE, "Employee.*", own);
        SpeedyPolicy denySalary = new SpeedyPolicy("no-salary", PolicyEffect.DENY, Set.of(PermissionType.READ),
                "Employee.salary", List.of());

        assertReadableOnVisibleRows(employee, List.of("id", "salary"), PolicyEffect.DENY, allowOwn);
        assertReadableOnVisibleRows(employee, List.of("id"), PolicyEffect.DENY, allowOwn, denySalary);
        assertReadableOnVisibleRows(employee, List.of("id"), PolicyEffect.DENY, allowOwn, denyOwn);
        assertReadableOnVisibleRows(employee, List.of("id"), PolicyEffect.ALLOW, denyOwn);
        assertReadableOnVisibleRows(employee, List.of(), PolicyEffect.DENY, allowOwnSalary);
        assertReadableOnVisibleRows(employee, List.of(), PolicyEffect.DENY, updateOwn);
        assertReadableOnVisibleRows(employee, List.of("id", "salary"), PolicyEffect.ALLOW);
    }

    private static void assertReadableOnVisibleRows(EntityMetadata entity, List<String> expected, PolicyEffect byDefault,
                                                    SpeedyPolicy... rules) throws NotFoundException {
        PolicyEngine engine = engineOf(byDefault, rules);
        for (String field : List.of("id", "salary")) {
            assertEquals(expected.contains(field) ? PolicyEffect.ALLOW : PolicyEffect.DENY,
                    engine.isReadableOnVisibleRows(entity.getField(field)), field + " " + List.of(rules));
        }
    }

    private static List<String> paths(List<QueryField> fields) {
        return fields.stream()
                .map(field -> field.getFieldMetadata().getOutputPropertyName()
                        + (field.isAssociated() ? "." + field.getAssociatedFieldMetadata().getOutputPropertyName() : ""))
                .toList();
    }

    private static SpeedyPolicy conditional(PolicyEffect effect, PermissionType action, String resource,
                                            Map<String, Object> condition) {
        return new SpeedyPolicy("rule", effect, Set.of(action), resource, List.of(new QueryCondition(condition)));
    }

    private static boolean allowsUpdate(SpeedyEntity row, Map<String, Object> condition) {
        PolicyEngine engine = engineOf(PolicyEffect.DENY,
                conditional(PolicyEffect.ALLOW, PermissionType.UPDATE, "Product.*", condition));
        return engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.entity(row.getMetadata()), row) == PolicyEffect.ALLOW;
    }

    private static MetaModel productsInCategories() throws NotFoundException {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder category = builder.entity("Category");
        category.keyField("id", "ID", ColumnType.VARCHAR);
        category.field("name", "NAME", ColumnType.VARCHAR);
        EntityBuilder product = builder.entity("Product");
        product.keyField("id", "ID", ColumnType.VARCHAR);
        product.field("name", "NAME", ColumnType.VARCHAR);
        product.field("category", "CATEGORY_ID", ColumnType.VARCHAR)
                .associateWith(category.keyFields().iterator().next());
        return builder.build();
    }

    private static SpeedyEntity category(MetaModel model, String id, String name) throws NotFoundException {
        SpeedyEntity row = new SpeedyEntity(model.findEntityMetadata("Category"));
        row.put("id", new SpeedyText(id));
        row.put("name", new SpeedyText(name));
        return row;
    }

    private static SpeedyEntity product(MetaModel model, String name, SpeedyValue category) throws NotFoundException {
        SpeedyEntity row = new SpeedyEntity(model.findEntityMetadata("Product"));
        row.put("id", new SpeedyText("p1"));
        row.put("name", new SpeedyText(name));
        row.put("category", category);
        return row;
    }

    @Test
    void unconditionalWholeEntityDeny_blocksTheEntityGate() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyPolicy denyAll = new SpeedyPolicy("deny-employees", PolicyEffect.DENY,
                Set.of(PermissionType.READ), "Employee.*", List.of());

        assertTrue(engineOf(PolicyEffect.DENY, denyAll).isAuthorized(PermissionType.READ, PolicyTarget.entity(employee)) == PolicyEffect.DENY);
        assertTrue(engineOf(PolicyEffect.ALLOW, denyAll).isAuthorized(PermissionType.READ, PolicyTarget.entity(employee)) == PolicyEffect.DENY);
    }

    @Test
    void fieldSpecificUnconditionalDeny_doesNotBlockTheEntityGate() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyPolicy denySalaryOnly = new SpeedyPolicy("deny-salary", PolicyEffect.DENY,
                Set.of(PermissionType.READ), "Employee.salary", List.of());

        assertFalse(engineOf(PolicyEffect.ALLOW, denySalaryOnly).isAuthorized(PermissionType.READ, PolicyTarget.entity(employee)) == PolicyEffect.DENY);
    }

    @Test
    void fieldSpecificAllow_preventsTheEntityGateFromBlocking() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyPolicy allowSalaryOnly = new SpeedyPolicy("allow-salary", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.salary", List.of());

        assertFalse(engineOf(PolicyEffect.DENY, allowSalaryOnly).isAuthorized(PermissionType.READ, PolicyTarget.entity(employee)) == PolicyEffect.DENY);
    }

    @Test
    void sampleIssuePolicy_endToEnd() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        FieldMetadata salary = employee.getField("salary");
        FieldMetadata name = employee.getField("name");

        SpeedyPolicy hrCanReadSalaries = new SpeedyPolicy("hr-can-read-salaries", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ),
                "Employee.salary",
                List.of());
        SpeedyPolicy userOwnsRecord = new SpeedyPolicy("user-owns-record", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ, PermissionType.UPDATE),
                "Employee.*",
                List.of(new QueryCondition(Map.of("ownerId", "${principal.id}"))));
        PolicyEngine engine = engineOf(PolicyEffect.DENY, hrCanReadSalaries, userOwnsRecord);

        SpeedyEntity ownRow = rowWithOwner(employee, "u1");
        SpeedyEntity otherRow = rowWithOwner(employee, "u2");

        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, salary), ownRow) == PolicyEffect.ALLOW);
        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, salary), otherRow) == PolicyEffect.ALLOW);

        assertTrue(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), ownRow) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.READ, PolicyTarget.field(employee, name), otherRow) == PolicyEffect.ALLOW);
        assertTrue(engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.field(employee, name), ownRow) == PolicyEffect.ALLOW);
        assertFalse(engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.field(employee, name), otherRow) == PolicyEffect.ALLOW);
    }

    @Test
    void rowVisibilityConditions_unconditionalAllow_injectsNoRestriction() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyPolicy allowSalaryUnconditional = new SpeedyPolicy("hr-can-read-salaries", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.salary", List.of());
        PolicyEngine engine = engineOf(PolicyEffect.DENY, allowSalaryUnconditional);

        assertTrue(engine.rowVisibilityConditions(employee).isEmpty());
    }

    @Test
    void rowVisibilityConditions_noReadAccessAtAll_injectsNoRestriction() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        assertTrue(engineOf(PolicyEffect.DENY).rowVisibilityConditions(employee).isEmpty());
    }

    @Test
    void rowVisibilityConditions_conditionalAllow_translatesToFieldEqualsCondition() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyPolicy ownsRecord = new SpeedyPolicy("user-owns-record", PolicyEffect.ALLOW,
                Set.of(PermissionType.READ), "Employee.*",
                List.of(new QueryCondition(Map.of("ownerId", "${principal.id}"))));
        PolicyEngine engine = engineOf(PolicyEffect.DENY, ownsRecord);

        List<Condition> conditions = engine.rowVisibilityConditions(employee);
        assertEquals(1, conditions.size());
        BinaryCondition binaryCondition = assertInstanceOf(BinaryCondition.class, conditions.get(0));
        assertEquals("ownerId", binaryCondition.getField().getMetadataForParsing().getOutputPropertyName());
    }

    /// Without a restriction the keys and the number of all rows would be disclosed.
    @Test
    void rowVisibilityConditions_undecidedCondition_findsNoRow() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();

        for (Map<String, Object> undecided : UNDECIDED) {
            PolicyEngine engine = engineOf(PolicyEffect.DENY,
                    conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.*", undecided));
            List<Condition> conditions = engine.rowVisibilityConditions(employee);
            assertEquals(1, conditions.size(), undecided.toString());
            assertFindsNoRow(conditions.get(0));
        }
    }

    /// Another rule still finds its rows, and so does another part of the same condition.
    @Test
    void rowVisibilityConditions_leaveOutOnlyWhatIsUndecided() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        Map<String, Object> undecided = Map.of("ownerId", "${principal.missing}");
        Map<String, Object> decided = Map.of("name", "public");

        for (PolicyEngine engine : List.of(
                engineOf(PolicyEffect.DENY,
                        conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.*", undecided),
                        conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.*", decided)),
                engineOf(PolicyEffect.DENY, conditional(PolicyEffect.ALLOW, PermissionType.READ, "Employee.*",
                        Map.of("$or", List.of(undecided, decided)))))) {
            BooleanCondition either = assertInstanceOf(BooleanCondition.class,
                    engine.rowVisibilityConditions(employee).get(0));
            assertEquals(ConditionOperator.OR, either.getOperator());
            assertEquals(2, either.getConditions().size());
            assertFindsNoRow(withoutGroupOfOne(either.getConditions().get(0)));
            assertEquals("name", assertInstanceOf(BinaryCondition.class, withoutGroupOfOne(either.getConditions().get(1)))
                    .getField().getFieldMetadata().getOutputPropertyName());
        }
    }

    private static final List<Map<String, Object>> UNDECIDED = List.of(
            Map.of("unknown", "x"),
            Map.of("ownerId", "${principal.missing}"),
            Map.of("ownerId", Map.of("$ne", "${principal.missing}")),
            Map.of("ownerId", Map.of("$gte", "${principal.missing}")),
            Map.of("ownerId", Map.of("$in", List.of("${principal.id}"))),
            Map.of("ownerId", Map.of("$nin", List.of("${principal.id}"))),
            Map.of("ownerId", Map.of("$isnull", false)));

    /// Dropping the rule would be right for an Allow and wrong for a Deny.
    @Test
    void undecidedCondition_neverAllowsAndAlwaysDenies() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        SpeedyEntity row = rowWithOwner(employee, "u1");
        PolicyTarget name = PolicyTarget.field(employee, employee.getField("name"));

        for (Map<String, Object> undecided : UNDECIDED) {
            for (PermissionType action : PermissionType.values()) {
                assertEquals(PolicyEffect.DENY, engineOf(PolicyEffect.DENY,
                        conditional(PolicyEffect.ALLOW, action, "Employee.*", undecided))
                        .isAuthorized(action, name, row), action + " " + undecided);
                assertEquals(PolicyEffect.DENY, engineOf(PolicyEffect.ALLOW,
                        conditional(PolicyEffect.DENY, action, "Employee.*", undecided))
                        .isAuthorized(action, name, row), action + " " + undecided);
            }
        }
    }

    /// All conditions of a rule have to be met. One that is not settles it, whatever the others say.
    @Test
    void undecidedCondition_doesNotMatterIfAnotherOneIsNotMet() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        PolicyTarget name = PolicyTarget.field(employee, employee.getField("name"));
        PolicyEngine engine = engineOf(PolicyEffect.ALLOW, new SpeedyPolicy("deny", PolicyEffect.DENY,
                Set.of(PermissionType.UPDATE), "Employee.*", List.of(
                new QueryCondition(Map.of("unknown", "x")), new QueryCondition(Map.of("ownerId", "u1")))));

        assertEquals(PolicyEffect.DENY, engine.isAuthorized(PermissionType.UPDATE, name, rowWithOwner(employee, "u1")));
        assertEquals(PolicyEffect.ALLOW, engine.isAuthorized(PermissionType.UPDATE, name, rowWithOwner(employee, "u2")));
    }

    /// A variable set to null has a value, unlike one that is not set.
    @Test
    void variableSetToNull_isDecided() throws NotFoundException {
        EntityMetadata employee = employeeMetadata();
        PolicyDocument document = new PolicyDocument(PolicyEffect.DENY, List.of(
                conditional(PolicyEffect.ALLOW, PermissionType.UPDATE, "Employee.*", Map.of("ownerId", "${team}"))));
        PolicyEngine engine = new PolicyEngine(PolicyBuilder.from(document).variable("team", null).build());
        SpeedyEntity unowned = new SpeedyEntity(employee);
        unowned.put("ownerId", SpeedyNull.SPEEDY_NULL);

        assertEquals(PolicyEffect.ALLOW,
                engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.entity(employee), unowned));
        assertEquals(PolicyEffect.DENY,
                engine.isAuthorized(PermissionType.UPDATE, PolicyTarget.entity(employee), rowWithOwner(employee, "u1")));
    }

    /// Neither below nor above anything, on either side.
    @Test
    void emptyValue_meetsNoComparison() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity unnamed = product(model, "x", category(model, "c1", "Tools"));
        unnamed.put("name", SpeedyNull.SPEEDY_NULL);

        for (String operator : List.of("$gt", "$gte", "$lt", "$lte")) {
            assertFalse(allowsUpdate(unnamed, Map.of("name", Map.of(operator, "m"))), operator);
            assertFalse(allowsUpdate(unnamed, Map.of("id", Map.of(operator, "$name"))), operator);
            assertFalse(allowsUpdate(unnamed, Map.of("name", Map.of(operator, "$name"))), operator);
        }
        assertFalse(allowsUpdate(unnamed, Map.of("name", Map.of("$between", List.of("a", "z")))));
        assertFalse(allowsUpdate(unnamed, Map.of("name", Map.of("$matches", "*"))));
        assertFalse(allowsUpdate(unnamed, Map.of("name", "")));
        assertTrue(allowsUpdate(unnamed, Map.of("name", "$isnull")));
        assertTrue(allowsUpdate(unnamed, Map.of("name", Map.of("$ne", "m"))));
        assertTrue(allowsUpdate(unnamed, Map.of("name", Map.of("$nin", List.of("m")))));
    }

    @Test
    void singleValueInPlaceOfAList_isAListOfOne() throws NotFoundException {
        MetaModel model = productsInCategories();
        SpeedyEntity hammer = product(model, "Hammer", category(model, "c1", "Tools"));

        assertTrue(allowsUpdate(hammer, Map.of("name", Map.of("$in", "Hammer"))));
        assertFalse(allowsUpdate(hammer, Map.of("name", Map.of("$in", "Nail"))));
        assertFalse(allowsUpdate(hammer, Map.of("name", Map.of("$nin", "Hammer"))));
        assertTrue(allowsUpdate(hammer, Map.of("name", Map.of("$nin", "Nail"))));
    }

    private static Condition withoutGroupOfOne(Condition condition) {
        return condition instanceof BooleanCondition group && group.getConditions().size() == 1
                ? group.getConditions().get(0)
                : condition;
    }

    private static void assertFindsNoRow(Condition condition) {
        BooleanCondition contradiction = assertInstanceOf(BooleanCondition.class, condition);
        assertEquals(ConditionOperator.AND, contradiction.getOperator());
        assertEquals(List.of(ConditionOperator.ISNULL, ConditionOperator.ISNOTNULL),
                contradiction.getConditions().stream().map(Condition::getOperator).toList());
        assertEquals(List.of("id", "id"), contradiction.getConditions().stream()
                .map(part -> ((BinaryCondition) part).getField().getFieldMetadata().getOutputPropertyName()).toList());
    }
}

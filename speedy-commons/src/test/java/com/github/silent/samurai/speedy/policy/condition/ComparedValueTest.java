package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.SpeedyDouble;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyInt;
import com.github.silent.samurai.speedy.models.SpeedyText;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// The queries and the writes of real databases are in {@code RuleValueTypeTest}.
class ComparedValueTest {

    private static final String OWNER = "0f8fad5b-d9cb-469f-a165-70867728950e";

    private EntityMetadata invoice;
    private SpeedyEntity row;

    @BeforeEach
    void setUp() throws SpeedyHttpException {
        MetaModelBuilder model = MetadataBuilder.builder();
        EntityBuilder customer = model.entity("Customer");
        customer.keyField("id", "ID", ColumnType.INTEGER);
        EntityBuilder entity = model.entity("Invoice");
        entity.keyField("id", "ID", ColumnType.INTEGER);
        entity.field("amount", "AMOUNT", ColumnType.DOUBLE);
        entity.field("quantity", "QUANTITY", ColumnType.INTEGER);
        entity.field("owner", "OWNER", ColumnType.UUID);
        entity.field("customer", "CUSTOMER_ID", ColumnType.INTEGER).associateWith("Customer", "id");
        MetaModel metaModel = model.build();
        invoice = metaModel.findEntityMetadata("Invoice");

        SpeedyEntity linked = new SpeedyEntity(metaModel.findEntityMetadata("Customer"));
        linked.put(linked.getMetadata().field("id"), new SpeedyInt(7L));
        row = new SpeedyEntity(invoice);
        row.put(invoice.field("amount"), new SpeedyDouble(1000000.0));
        row.put(invoice.field("quantity"), new SpeedyInt(5L));
        row.put(invoice.field("owner"), new SpeedyText(OWNER));
        row.put(invoice.field("customer"), linked);
    }

    @Test
    void anAssociationIsComparedInTheTypeOfItsKey() {
        assertEquals(ConditionResult.MET, evaluate("customer", "7"));
        assertEquals(new SpeedyInt(7L), inQuery("customer", "7"));
        assertEquals(ConditionResult.NOT_MET, evaluate("customer", "nobody"));
    }

    @Test
    void aUuidIsTheSameInCapitalLetters() {
        assertEquals(ConditionResult.MET, evaluate("owner", OWNER.toUpperCase()));
        assertEquals(new SpeedyText(OWNER), inQuery("owner", OWNER.toUpperCase()));
        assertEquals(ConditionResult.NOT_MET, evaluate("owner", "nobody"));
    }

    @Test
    void twoFieldsAreComparedAsNumbers() {
        assertEquals(ConditionResult.MET, evaluate("quantity", Map.of("$lt", "$amount")));
        assertEquals(ConditionResult.NOT_MET, evaluate("amount", Map.of("$lt", "$quantity")));
    }

    /// Undecided, so that a Deny with it applies.
    @Test
    void aTextIsNoLimitForANumber() {
        assertEquals(ConditionResult.UNDECIDED, evaluate("amount", Map.of("$gt", "a lot")));
        assertEquals(ConditionResult.UNDECIDED, evaluate("amount", Map.of("$between", List.of(1, "a lot"))));
    }

    private ConditionResult evaluate(String field, Object value) {
        return new QueryCondition(Map.of(field, value)).evaluate(context());
    }

    private SpeedyValue inQuery(String field, Object value) {
        Condition condition = new QueryCondition(Map.of(field, value)).toQueryCondition(context());
        return ((BinaryCondition) condition).getLiteral().value();
    }

    private ConditionContext context() {
        return new ConditionContext(row, Map.of(), invoice);
    }
}

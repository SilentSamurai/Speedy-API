package com.github.silent.samurai.speedy.jooq.impl.query;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.OrderByOperator;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.AssociationColumn;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.jooq.impl.Dialects;
import com.github.silent.samurai.speedy.jooq.impl.conversion.TypeConverter;
import com.github.silent.samurai.speedy.jooq.impl.dialect.DefaultDialect;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.models.SpeedyZonedDateTime;
import com.github.silent.samurai.speedy.models.aggregate.Aggregate;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.AggregateResult;
import com.github.silent.samurai.speedy.models.aggregate.AggregateRow;
import com.github.silent.samurai.speedy.models.aggregate.GroupField;
import com.github.silent.samurai.speedy.models.aggregate.HavingCondition;
import com.github.silent.samurai.speedy.models.aggregate.SortKey;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectField;
import org.jooq.SelectJoinStep;
import org.jooq.SelectQuery;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/// Builds and runs the statement for an {@link AggregateQuery}.
///
/// The columns are named {@code g0, g1, …} for the group fields and {@code a0, a1, …} for the numbers,
/// and are read by position: {@code category.name} and {@code product.name} are both called {@code name}
/// in the database. A group field is several columns if it is a foreign key of several columns.
class JooqAggregateBuilder {

    private static final Logger LOGGER = LoggerFactory.getLogger(JooqAggregateBuilder.class);

    /// All the digits a double holds reliably. Adding up doubles leaves an error behind them:
    /// {@code 0.1 + 0.2} is {@code 0.30000000000000004}.
    private static final MathContext DOUBLE_DIGITS = new MathContext(15);

    private final AggregateQuery query;
    private final DSLContext dsl;
    private final DefaultDialect dialect;
    private final TypeConverter converter;
    private final JooqConditions conditions;

    private final Map<String, GroupColumns> groups = new LinkedHashMap<>();
    private final Map<String, TotalColumn> totals = new LinkedHashMap<>();

    private record GroupColumns(GroupField field, List<Field<Object>> expressions, List<String> names) {
    }

    /// @param exact whether the database calculates it without rounding
    private record TotalColumn(Aggregate aggregate, Field<?> expression, String name, boolean exact) {
    }

    JooqAggregateBuilder(AggregateQuery query, DSLContext dsl, TypeConverter converter) {
        this.query = query;
        this.dsl = dsl;
        this.dialect = Dialects.forJooq(dsl.dialect());
        this.converter = converter;
        this.conditions = new JooqConditions(dsl.dialect(), converter);
        int columns = 0;
        for (GroupField field : query.groupBy()) {
            List<Field<Object>> expressions = groupExpressions(field);
            List<String> names = new ArrayList<>();
            for (int i = 0; i < expressions.size(); i++) {
                names.add("g" + columns++);
            }
            groups.put(field.name(), new GroupColumns(field, expressions, names));
        }
        for (Aggregate aggregate : query.aggregates()) {
            totals.put(aggregate.name(), new TotalColumn(aggregate, totalExpression(aggregate), "a" + totals.size(),
                    isExact(aggregate)));
        }
    }

    AggregateResult execute() throws SpeedyHttpException {
        List<AggregateRow> rows = new ArrayList<>();
        for (Record record : pageStatement().fetch()) {
            rows.add(readRow(record));
        }
        return new AggregateResult(rows, countGroups(rows.size()));
    }

    // ---- statements ----

    SelectQuery<Record> pageStatement() throws SpeedyHttpException {
        List<SelectField<?>> columns = new ArrayList<>();
        for (GroupColumns group : groups.values()) {
            for (int i = 0; i < group.expressions().size(); i++) {
                columns.add(group.expressions().get(i).as(group.names().get(i)));
            }
        }
        for (TotalColumn total : totals.values()) {
            columns.add(total.expression().as(total.name()));
        }
        SelectQuery<Record> statement = groupedStatement(columns);
        statement.addOrderBy(order());
        long pageSize = query.page().getPageSize();
        statement.addLimit(query.page().getPageNo() * pageSize, pageSize);
        LOGGER.debug("SQL Aggregate Query: {} ", statement);
        return statement;
    }

    /// The groups on all pages. Needs no statement if this page shows where they end.
    private BigInteger countGroups(int rowsOnPage) throws SpeedyHttpException {
        int pageSize = query.page().getPageSize();
        int pageNo = query.page().getPageNo();
        if (rowsOnPage < pageSize && (rowsOnPage > 0 || pageNo == 0)) {
            return BigInteger.valueOf((long) pageNo * pageSize + rowsOnPage);
        }
        SelectQuery<Record> grouped = groupedStatement(List.of(DSL.count().as("n")));
        return dsl.selectCount().from(grouped.asTable("g")).fetchOne(0, BigInteger.class);
    }

    private SelectQuery<Record> groupedStatement(Collection<? extends SelectField<?>> columns) throws SpeedyHttpException {
        SelectJoinStep<Record> from = dsl.select(columns).from(JooqUtil.getTable(query.from(), dsl.dialect()));
        if (query.where() != null) {
            from.where(conditions.predicate(query.where()));
        }
        conditions.joinTo(from);
        SelectQuery<Record> statement = from.getQuery();
        for (GroupColumns group : groups.values()) {
            statement.addGroupBy(group.expressions());
        }
        if (query.having() != null) {
            statement.addHaving(having(query.having()));
        }
        return statement;
    }

    /// The order that was asked for, then all group fields, which leaves no two groups with the same place.
    private List<SortField<?>> order() throws SpeedyHttpException {
        List<SortField<?>> order = new ArrayList<>();
        for (SortKey key : query.orderBy()) {
            List<Field<?>> columns = totals.containsKey(key.name())
                    ? List.of(DSL.field(DSL.name(totals.get(key.name()).name())))
                    : sortColumns(groups.get(key.name()));
            for (Field<?> column : columns) {
                order.add(key.direction() == OrderByOperator.DESC ? column.desc() : column.asc());
            }
        }
        for (GroupColumns group : groups.values()) {
            if (query.orderBy().stream().noneMatch(key -> key.name().equals(group.field().name()))) {
                sortColumns(group).forEach(column -> order.add(column.asc()));
            }
        }
        return order;
    }

    private List<Field<?>> sortColumns(GroupColumns group) throws SpeedyHttpException {
        if (JooqConditions.isSortedByPosition(group.field().field())) {
            return conditions.getSortPaths(group.field().field());
        }
        List<Field<?>> columns = new ArrayList<>();
        group.names().forEach(name -> columns.add(DSL.field(DSL.name(name))));
        return columns;
    }

    private Condition having(HavingCondition condition) {
        if (condition instanceof HavingCondition.Combined group) {
            List<Condition> parts = group.parts().stream().map(this::having).toList();
            return group.operator() == ConditionOperator.OR ? DSL.or(parts) : DSL.and(parts);
        }
        HavingCondition.Compare comparison = (HavingCondition.Compare) condition;
        // Both sides as decimals: jOOQ would convert a value to the type of the function, so 2.5 to 2 for a count.
        Field<BigDecimal> total = totals.get(comparison.name()).expression().coerce(SQLDataType.NUMERIC);
        Field<BigDecimal> value = DSL.val(comparison.value());
        return switch (comparison.operator()) {
            case EQ -> total.eq(value);
            case NEQ -> total.ne(value);
            case LT -> total.lt(value);
            case LTE -> total.le(value);
            case GT -> total.gt(value);
            case GTE -> total.ge(value);
            default -> throw new IllegalStateException("Not a comparison: " + comparison.operator());
        };
    }

    // ---- columns ----

    private List<Field<Object>> groupExpressions(GroupField group) {
        List<Field<Object>> columns = conditions.getPaths(group.field());
        if (group.unit() == null) {
            return columns;
        }
        return List.of(dialect.truncate(columns.get(0), group.field().getMetadataForParsing().getColumnType(), group.unit()));
    }

    @SuppressWarnings("unchecked")
    private Field<?> totalExpression(Aggregate aggregate) {
        if (aggregate.field() == null) {
            return DSL.count();
        }
        Field<Object> column = conditions.getPath(aggregate.field());
        Field<? extends Number> number = (Field<? extends Number>) (Field<?>) column;
        return switch (aggregate.function()) {
            case COUNT -> DSL.count(column);
            case COUNT_DISTINCT -> DSL.countDistinct(column);
            case SUM -> DSL.sum(number);
            // As a floating-point number, because HSQLDB cuts the average of 1 and 2 to 1.
            case AVG -> DSL.avg(DSL.field("({0} * 1e0)", Double.class, column));
            case MIN -> DSL.min(column);
            case MAX -> DSL.max(column);
        };
    }

    private boolean isExact(Aggregate aggregate) {
        return switch (aggregate.function()) {
            case COUNT, COUNT_DISTINCT -> true;
            case AVG -> false;
            case SUM, MIN, MAX -> dialect.calculatesExactly(aggregate.field().getMetadataForParsing().getColumnType());
        };
    }

    // ---- result ----

    private AggregateRow readRow(Record record) throws SpeedyHttpException {
        int column = 0;
        Map<GroupField, List<Object>> values = new LinkedHashMap<>();
        for (GroupColumns group : groups.values()) {
            List<Object> raw = new ArrayList<>();
            for (int i = 0; i < group.expressions().size(); i++) {
                raw.add(record.get(column++));
            }
            values.put(group.field(), raw);
        }
        Map<String, BigDecimal> numbers = new LinkedHashMap<>();
        for (TotalColumn total : totals.values()) {
            numbers.put(total.aggregate().name(), readTotal(record, column++, total));
        }
        return new AggregateRow(readGroup(values), numbers);
    }

    private SpeedyEntity readGroup(Map<GroupField, List<Object>> values) throws SpeedyHttpException {
        SpeedyEntity group = new SpeedyEntity(query.from());
        for (Map.Entry<GroupField, List<Object>> entry : values.entrySet()) {
            if (!entry.getKey().field().isAssociated()) {
                put(group, entry.getKey().field().getFieldMetadata(), entry.getKey(), entry.getValue());
            }
        }
        for (Map.Entry<GroupField, List<Object>> entry : values.entrySet()) {
            QueryField field = entry.getKey().field();
            if (!field.isAssociated()) {
                continue;
            }
            FieldMetadata association = field.getFieldMetadata();
            if (!group.has(association)) {
                group.put(association, new SpeedyEntity(association.getAssociationMetadata()));
            }
            // An empty foreign key was grouped by as well: there is no linked entity to show fields of.
            if (group.get(association).isObject()) {
                put(group.get(association).asObject(), field.getAssociatedFieldMetadata(), entry.getKey(), entry.getValue());
            }
        }
        return group;
    }

    private void put(SpeedyEntity target, FieldMetadata field, GroupField group, List<Object> raw) throws SpeedyHttpException {
        if (!field.isAssociation()) {
            target.put(field, readValue(field, group, raw.get(0)));
            return;
        }
        if (raw.contains(null)) {
            target.put(field, SpeedyNull.SPEEDY_NULL);
            return;
        }
        SpeedyEntity linked = new SpeedyEntity(field.getAssociationMetadata());
        List<AssociationColumn> columns = field.getAssociationColumns();
        for (int i = 0; i < columns.size(); i++) {
            put(linked, columns.get(i).targetKeyField(), group, Collections.singletonList(raw.get(i)));
        }
        target.put(field, linked);
    }

    private SpeedyValue readValue(FieldMetadata field, GroupField group, Object raw) throws SpeedyHttpException {
        SpeedyValue value = converter.toSpeedyValue(raw, field);
        if (group.unit() != null && value instanceof SpeedyZonedDateTime start) {
            // The period was cut in UTC. The driver may return its start in another zone.
            return new SpeedyZonedDateTime(start.asZonedDateTime().withZoneSameInstant(ZoneOffset.UTC));
        }
        return value;
    }

    private static BigDecimal readTotal(Record record, int column, TotalColumn total) {
        if (total.exact()) {
            BigDecimal value = record.get(column, BigDecimal.class);
            return value == null ? null : plain(value);
        }
        Double value = record.get(column, Double.class);
        if (value == null || value.isNaN() || value.isInfinite()) {
            return null;
        }
        BigDecimal number = BigDecimal.valueOf(value);
        boolean calculated = total.aggregate().function() == AggregateFunction.SUM
                || total.aggregate().function() == AggregateFunction.AVG;
        return plain(calculated ? number.round(DOUBLE_DIGITS) : number);
    }

    /// Without the zeros at the end, whose number differs between databases.
    private static BigDecimal plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}

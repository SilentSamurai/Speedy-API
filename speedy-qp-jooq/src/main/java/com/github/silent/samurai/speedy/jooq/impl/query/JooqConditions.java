package com.github.silent.samurai.speedy.jooq.impl.query;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.EnumMode;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.AssociationColumn;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.*;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.jooq.impl.conversion.TypeConverter;
import com.github.silent.samurai.speedy.models.DynamicEnum;
import com.github.silent.samurai.speedy.models.SpeedyInt;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.util.*;
import java.util.stream.Collectors;

/// The part of a statement that is the same for a query of rows and one of groups: the columns that
/// fields stand for, the condition tree as a WHERE, and the joins both of them need.
///
/// One instance per statement, because it collects the joins.
class JooqConditions {

    private final Map<String, FieldMetadata> joins = new HashMap<>();
    private final Map<String, String> joinAlias = new HashMap<>();
    private final SQLDialect dialect;
    private final TypeConverter converter;

    JooqConditions(SQLDialect dialect, TypeConverter converter) {
        this.dialect = dialect;
        this.converter = converter;
    }

    private Param<Object> comparedValue(Field<Object> column, BinaryCondition bCondition, SpeedyValue speedyValue) {
        // The converter is dialect-aware, so the encoded value is already dialect-correct.
        return JooqUtil.comparedValue(column, converter.toColumnType(speedyValue, conversionField(bCondition.getField())));
    }

    /// The metadata describing a query field's value type. When the query path navigates into an
    /// association the value is typed by the associated (target) field; otherwise by the field itself.
    /// This keys off the {@code QueryField}'s own association flag (set during query construction),
    /// which is deliberately distinct from {@link FieldMetadata#isAssociation()} — see {@code NormalField}
    /// (always non-associated, even when wrapping an FK column) vs {@code AssociatedField}.
    private static FieldMetadata conversionField(QueryField queryField) {
        return queryField.isAssociated()
                ? queryField.getAssociatedFieldMetadata()
                : queryField.getFieldMetadata();
    }

    org.jooq.Condition captureBooleanPredicate(BooleanCondition condition) throws SpeedyHttpException {
        List<org.jooq.Condition> predicates = new ArrayList<>();
        for (Condition subCondition : condition.getConditions()) {
            org.jooq.Condition jqCondition = predicate(subCondition);
            predicates.add(jqCondition);
        }
        if (condition.getOperator() == ConditionOperator.OR) {
            return predicates.stream()
                    .reduce(DSL.noCondition(), org.jooq.Condition::or);
        }
        return predicates.stream()
                .reduce(DSL.noCondition(), org.jooq.Condition::and);
    }

    org.jooq.Condition matchPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        SpeedyValue speedyValue = bCondition.getLiteral().value();
        if (!speedyValue.isText()) {
            throw new BadRequestException("only text values are supported for $matches.");
        }
        Field<Object> path = getPath(bCondition.getField());
        return path.like(DSL.value(toLikePattern(speedyValue.asText()))).escape('\\');
    }

    /// Translates a {@code $matches} pattern to LIKE: {@code *} is any run of characters and
    /// {@code ?} exactly one. Everything LIKE itself treats as special is escaped, starting with the
    /// escape character, so it matches literally.
    private static String toLikePattern(String pattern) {
        return pattern
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
                .replace('*', '%')
                .replace('?', '_');
    }

    org.jooq.Condition equalPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            if (speedyValue.isNull()) {
                Field<?> field = getPath(bCondition.getField());
                return field.isNull();
            } else {
                Field<Object> path = getPath(bCondition.getField());
                Param<Object> value = comparedValue(path, bCondition, speedyValue);
                return path.equal(value);
            }
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.equal(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition notEqualPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            if (speedyValue.isNull()) {
                Field<Object> field = getPath(bCondition.getField());
                return field.isNotNull();
            } else {
                Field<Object> path = getPath(bCondition.getField());
                Param<Object> value = comparedValue(path, bCondition, speedyValue);
                return path.notEqual(value);
            }
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.notEqual(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition lessThanPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            Field<Object> path = getPath(bCondition.getField());
            Param<Object> value = comparedValue(path, bCondition, speedyValue);
            return path.lessThan(value);
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.lessThan(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition greaterThanPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            Field<Object> path = getPath(bCondition.getField());
            Param<Object> value = comparedValue(path, bCondition, speedyValue);
            return path.greaterThan(value);
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.greaterThan(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition lessThanOrEqualToPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            Field<Object> path = getPath(bCondition.getField());
            Param<Object> value = comparedValue(path, bCondition, speedyValue);
            return path.lessOrEqual(value);
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.lessOrEqual(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition greaterThanOrEqualToPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        Expression expression = bCondition.getExpression();
        if (expression instanceof Literal l) {
            SpeedyValue speedyValue = l.value();
            if (!speedyValue.isValue()) {
                throw new BadRequestException("OBJECT & COLLECTION Operation not supported");
            }
            Field<Object> path = getPath(bCondition.getField());
            Param<Object> value = comparedValue(path, bCondition, speedyValue);
            return path.greaterOrEqual(value);
        } else if (expression instanceof Identifier identifier) {
            Field<Object> path = getPath(bCondition.getField());
            Field<Object> value = getPath(identifier.field());
            return path.greaterOrEqual(value);
        } else {
            throw new BadRequestException("Unresolved variable reference in query condition; variable references must be resolved before SQL generation");
        }
    }

    org.jooq.Condition inPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        SpeedyValue speedyValue = bCondition.getLiteral().value();
        if (speedyValue.isCollection()) {
            Field<Object> path = getPath(bCondition.getField());
            return path.in(comparedValues(path, bCondition, speedyValue.asCollection()));
        }
        if (!speedyValue.isValue()) {
            throw new BadRequestException("OBJECT Operation not supported");
        }
        Field<Object> path = getPath(bCondition.getField());
        Param<Object> value = comparedValue(path, bCondition, speedyValue);
        return path.in(value);
    }

    private List<Param<Object>> comparedValues(Field<Object> column, BinaryCondition bCondition,
                                               Collection<SpeedyValue> values) {
        return values.stream().map(value -> comparedValue(column, bCondition, value)).toList();
    }

    org.jooq.Condition notInPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        SpeedyValue speedyValue = bCondition.getLiteral().value();
        if (speedyValue.isCollection()) {
            Field<Object> path = getPath(bCondition.getField());
            return path.notIn(comparedValues(path, bCondition, speedyValue.asCollection()));
        }
        if (!speedyValue.isValue()) {
            throw new BadRequestException("OBJECT Operation not supported");
        }
        Field<Object> path = getPath(bCondition.getField());
        Param<Object> value = comparedValue(path, bCondition, speedyValue);
        return path.notIn(List.of(value));
    }

    /**
     * Translates a {@code $between} condition to a JOOQ {@code Field.between(low, high)} predicate.
     */
    org.jooq.Condition betweenPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        SpeedyValue speedyValue = bCondition.getLiteral().value();
        SpeedyValue[] arr = speedyValue.asCollection().toArray(new SpeedyValue[0]);
        Field<Object> path = getPath(bCondition.getField());
        return path.between(comparedValue(path, bCondition, arr[0]), comparedValue(path, bCondition, arr[1]));
    }

    private static boolean comparesOrder(ConditionOperator operator) {
        return switch (operator) {
            case LT, GT, LTE, GTE, BETWEEN -> true;
            default -> false;
        };
    }

    /// Whether clients see the position of an enum and the column holds something else.
    private static boolean isOrderedOtherwise(FieldMetadata fieldMetadata) {
        return TypeConverter.isTranslatedEnum(fieldMetadata)
                && fieldMetadata.getOperationalEnumMode() == EnumMode.ORDINAL;
    }

    /// Below and above follow the order of the enum, which is the one clients see. A column that holds
    /// names or codes of the application has another order, so it is compared with a list of all values
    /// that are in the range.
    private org.jooq.Condition enumOrderPredicate(BinaryCondition bCondition) throws SpeedyHttpException {
        FieldMetadata enumField = conversionField(bCondition.getField());
        if (!(bCondition.getExpression() instanceof Literal literal)) {
            throw new BadRequestException("'" + enumField.getOutputPropertyName()
                    + "' can be below or above a value, but not another field");
        }
        List<SpeedyValue> limits = literal.value().isCollection()
                ? List.copyOf(literal.value().asCollection()) : List.of(literal.value());
        List<Param<Object>> inRange = new ArrayList<>();
        for (DynamicEnum.Variant variant : enumField.getDynamicEnum().values()) {
            if (isInRange(variant.code(), bCondition.getOperator(), limits)) {
                inRange.add(DSL.value(converter.toColumnType(new SpeedyInt((long) variant.code()), enumField)));
            }
        }
        return getPath(bCondition.getField()).in(inRange);
    }

    /// Whether the field has an order of its own, for the reason given at {@link #enumOrderPredicate}.
    static boolean isSortedByPosition(QueryField queryField) {
        return isOrderedOtherwise(conversionField(queryField));
    }

    /// The columns of {@code queryField} in the form to sort by.
    List<Field<?>> getSortPaths(QueryField queryField) throws SpeedyHttpException {
        List<Field<Object>> paths = getPaths(queryField);
        if (!isSortedByPosition(queryField)) {
            return List.copyOf(paths);
        }
        FieldMetadata enumField = conversionField(queryField);
        Map<Field<Object>, Field<Integer>> positions = new LinkedHashMap<>();
        for (DynamicEnum.Variant variant : enumField.getDynamicEnum().values()) {
            positions.put(DSL.value(converter.toColumnType(new SpeedyInt((long) variant.code()), enumField)),
                    DSL.inline(variant.code()));
        }
        return List.of(DSL.case_(paths.get(0)).mapFields(positions));
    }

    private static boolean isInRange(long code, ConditionOperator operator, List<SpeedyValue> limits) {
        if (limits.stream().anyMatch(SpeedyValue::isNull)) {
            return false;
        }
        long limit = limits.get(0).asInt();
        return switch (operator) {
            case LT -> code < limit;
            case GT -> code > limit;
            case LTE -> code <= limit;
            case GTE -> code >= limit;
            case BETWEEN -> code >= limit && code <= limits.get(1).asInt();
            default -> throw new IllegalArgumentException("Not an order: " + operator);
        };
    }

    /**
     * Translates an {@code $isnull} condition to a JOOQ {@code Field.isNull()} predicate. A
     * multi-column foreign key is null only when every one of its columns is.
     */
    org.jooq.Condition isNullPredicate(BinaryCondition bCondition) {
        org.jooq.Condition predicate = DSL.noCondition();
        for (Field<Object> path : getPaths(bCondition.getField())) {
            predicate = predicate.and(path.isNull());
        }
        return predicate;
    }

    /**
     * Translates an {@code $isnotnull} condition to a JOOQ {@code Field.isNotNull()} predicate. A
     * multi-column foreign key is set as soon as any of its columns is.
     */
    org.jooq.Condition isNotNullPredicate(BinaryCondition bCondition) {
        org.jooq.Condition predicate = DSL.noCondition();
        for (Field<Object> path : getPaths(bCondition.getField())) {
            predicate = predicate.or(path.isNotNull());
        }
        return predicate;
    }

    org.jooq.Condition predicate(Condition condition) throws SpeedyHttpException {
        ConditionOperator operator = condition.getOperator();
        if (operator == ConditionOperator.AND || operator == ConditionOperator.OR) {
            return captureBooleanPredicate((BooleanCondition) condition);
        }

        BinaryCondition bCondition = (BinaryCondition) condition;
        rejectScalarComparisonOnCompositeForeignKey(bCondition);
        if (comparesOrder(operator) && isOrderedOtherwise(conversionField(bCondition.getField()))) {
            return enumOrderPredicate(bCondition);
        }

        return switch (condition.getOperator()) {
            case EQ:
                yield equalPredicate(bCondition);
            case NEQ:
                yield notEqualPredicate(bCondition);
            case LT:
                yield lessThanPredicate(bCondition);
            case GT:
                yield greaterThanPredicate(bCondition);
            case LTE:
                yield lessThanOrEqualToPredicate(bCondition);
            case GTE:
                yield greaterThanOrEqualToPredicate(bCondition);
            case IN:
                yield inPredicate(bCondition);
            case NOT_IN:
                yield notInPredicate(bCondition);
            case PATTERN_MATCHING:
                yield matchPredicate(bCondition);
            case BETWEEN:
                yield betweenPredicate(bCondition);
            case ISNULL:
                yield isNullPredicate(bCondition);
            case ISNOTNULL:
                yield isNotNullPredicate(bCondition);
            case AND:
            case OR:
                throw new BadRequestException("Unknown Operator");
        };
    }

    /// Rejects comparing a multi-column foreign key against a single value. Such a field has no one
    /// column to compare — only a navigated path ({@code order.productId}) or a null check addresses
    /// it meaningfully.
    private void rejectScalarComparisonOnCompositeForeignKey(BinaryCondition bCondition) throws BadRequestException {
        ConditionOperator operator = bCondition.getOperator();
        if (operator == ConditionOperator.ISNULL || operator == ConditionOperator.ISNOTNULL) {
            return;
        }
        QueryField queryField = bCondition.getField();
        if (queryField.isAssociated() || !queryField.getFieldMetadata().isCompositeAssociation()) {
            return;
        }
        throw new BadRequestException(String.format(
                "'%s' is a foreign key spanning %d columns and cannot be compared to a single value — " +
                        "reference one of %s's key fields instead (e.g. '%s.%s')",
                queryField.getFieldMetadata().getOutputPropertyName(),
                queryField.getFieldMetadata().getAssociationColumns().size(),
                queryField.getFieldMetadata().getAssociationMetadata().getName(),
                queryField.getFieldMetadata().getOutputPropertyName(),
                queryField.getFieldMetadata().getAssociatedFieldMetadata().getOutputPropertyName()));
    }

    // foreign key table and fkfield(s) — all of them, so two associations to the same table that
    // happen to share their first column still get their own join.
    String getJoinKey(EntityMetadata fkEntityMetadata, FieldMetadata fieldMetadata) {
        String columns = fieldMetadata.getAssociationColumns().stream()
                .map(AssociationColumn::localDbColumnName)
                .collect(Collectors.joining(","));
        return String.format("%s.%s", fkEntityMetadata.getDbTableName(),
                columns.isEmpty() ? fieldMetadata.getDbColumnName() : columns);
    }

    String getTableAlias(EntityMetadata fkEntityMetadata) {
        return String.format("%s_%s", fkEntityMetadata.getName(), joinAlias.size() + 1);
    }

    /// The column in the form a comparison and an ORDER BY can rely on — see
    /// {@link JooqUtil#comparable}, which the key paths use too. The selected columns are built
    /// separately and stay untouched, so what a query returns is still the raw stored value.
    private Field<Object> comparable(Field<Object> column, FieldMetadata fieldMetadata) {
        return JooqUtil.comparable(column, fieldMetadata, dialect);
    }

    Field<Object> getPath(QueryField queryField) {
        return getPaths(queryField).get(0);
    }

    /// Every column {@code queryField} addresses: one for a navigated association path or a plain
    /// column, several when the field is a foreign key spanning the columns of a composite key.
    List<Field<Object>> getPaths(QueryField queryField) {
        if (queryField.isAssociated()) {
            FieldMetadata fkMetadata = queryField.getAssociatedFieldMetadata();
            String key = getJoinKey(fkMetadata.getEntityMetadata(), queryField.getFieldMetadata());
            joins.put(key, queryField.getFieldMetadata());
            if (!joinAlias.containsKey(key)) {
                String alias = getTableAlias(fkMetadata.getEntityMetadata());
                joinAlias.put(key, alias);
            }
            String alias = joinAlias.get(key);
            return List.of(comparable(JooqUtil.getColumnWithTableAlias(alias, fkMetadata, dialect), fkMetadata));
        } else {
            FieldMetadata fieldMetadata = queryField.getFieldMetadata();
            return JooqUtil.getColumns(fieldMetadata, dialect).stream()
                    .map(column -> comparable(column, fieldMetadata))
                    .toList();
        }
    }

    /// Adds a join for every linked entity that {@link #predicate} or {@link #getPaths} came across, so
    /// call it last.
    void joinTo(SelectJoinStep<? extends Record> query) {
        for (FieldMetadata join : joins.values()) {
            // the foreign key table to join
            Table<?> table = JooqUtil.getTable(join.getAssociationMetadata(), dialect);
            // foreign key field(s)
            List<Field<Object>> fromFields = JooqUtil.getColumns(join, dialect);
            String joinKey = getJoinKey(join.getAssociationMetadata(), join);
            String alias = joinAlias.get(joinKey);

            // A multi-column foreign key matches on every column of the target's key at once.
            List<AssociationColumn> associationColumns = join.getAssociationColumns();
            org.jooq.Condition on = DSL.noCondition();
            for (int i = 0; i < fromFields.size(); i++) {
                // primary key field, from foreign table
                Field<Object> joinField = JooqUtil.getColumnWithTableAlias(
                        alias, associationColumns.get(i).targetKeyField(), dialect);
                on = on.and(fromFields.get(i).eq(joinField));
            }
            // LEFT (outer) join: filtering on an association path must not silently drop source rows
            // whose FK is null — they are kept and excluded only if the predicate itself fails.
            query.leftJoin(table.as(alias)).on(on);
        }
    }
}

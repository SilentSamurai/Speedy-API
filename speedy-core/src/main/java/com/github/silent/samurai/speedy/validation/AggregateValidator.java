package com.github.silent.samurai.speedy.validation;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.DateUnit;
import com.github.silent.samurai.speedy.enums.ValueType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.AssociationColumn;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.models.aggregate.Aggregate;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.GroupField;
import com.github.silent.samurai.speedy.models.aggregate.HavingCondition;

/// Checks that the fields of an {@code $aggregate} request suit what it does with them, and the limits on
/// conditions. The rules of {@code $where} are those of {@code $query}.
class AggregateValidator {

    private final DefaultQueryValidator queryValidator;
    private final int maxConditionDepth;
    private final int maxConditionCount;

    AggregateValidator(DefaultQueryValidator queryValidator, int maxConditionDepth, int maxConditionCount) {
        this.queryValidator = queryValidator;
        this.maxConditionDepth = maxConditionDepth;
        this.maxConditionCount = maxConditionCount;
    }

    void validate(AggregateQuery query) throws BadRequestException {
        queryValidator.validateWhere(query.where());
        for (GroupField group : query.groupBy()) {
            requireShown(group.field(), group.name());
            validateGroupField(group);
        }
        for (Aggregate aggregate : query.aggregates()) {
            if (aggregate.field() != null) {
                requireShown(aggregate.field(), GroupField.name(aggregate.field()));
                validateAggregate(aggregate);
            }
        }
        if (query.having() != null) {
            if (depth(query.having()) > maxConditionDepth) {
                throw new BadRequestException("$having is nested too deep (max " + maxConditionDepth + ")");
            }
            if (count(query.having()) > maxConditionCount) {
                throw new BadRequestException("too many conditions in $having (max " + maxConditionCount + ")");
            }
        }
    }

    private static void validateGroupField(GroupField group) throws BadRequestException {
        FieldMetadata field = group.field().getMetadataForParsing();
        // A path to a key of several columns: the join reaches only one of them.
        boolean unreachable = group.field().isAssociated() && field.isCompositeAssociation();
        if (field.isCollection() || isLargeObject(field) || unreachable) {
            throw new BadRequestException("Field '" + group.name() + "' cannot be grouped by");
        }
        if (group.unit() == null) {
            return;
        }
        boolean hasDate = !field.isAssociation() && (field.getValueType() == ValueType.DATE
                || field.getValueType() == ValueType.DATE_TIME || field.getValueType() == ValueType.ZONED_DATE_TIME);
        if (!hasDate) {
            throw new BadRequestException("Field '" + group.name() + "' has no date, so it cannot be grouped by "
                    + group.unit().wireName());
        }
        if (group.unit() == DateUnit.HOUR && field.getValueType() == ValueType.DATE) {
            throw new BadRequestException("Field '" + group.name() + "' has no time, so it cannot be grouped by hour");
        }
    }

    private static void validateAggregate(Aggregate aggregate) throws BadRequestException {
        FieldMetadata field = aggregate.field().getMetadataForParsing();
        if (aggregate.function().needsNumber()) {
            boolean isNumber = !field.isAssociation() && !field.isCollection()
                    && (field.getValueType() == ValueType.INT || field.getValueType() == ValueType.FLOAT);
            if (!isNumber) {
                throw new BadRequestException("Field '" + GroupField.name(aggregate.field()) + "' is not a number, so '"
                        + aggregate.name() + "' cannot use " + aggregate.function().wireName());
            }
        } else if (field.isCollection() || field.isCompositeAssociation()
                || (aggregate.function() == AggregateFunction.COUNT_DISTINCT && isLargeObject(field))) {
            throw new BadRequestException("Field '" + GroupField.name(aggregate.field()) + "' cannot be counted");
        }
    }

    /// Whatever the policy says: a field that no response shows is not shown here either, nor what can be
    /// calculated from it. A sensitive field is not returned as a group although a list returns it: like
    /// in {@code $field} references, it is not to be worked with.
    private static void requireShown(QueryField path, String name) throws BadRequestException {
        boolean shown = isShown(path.getFieldMetadata());
        if (path.isAssociated()) {
            shown = shown && isShown(path.getAssociatedFieldMetadata());
        }
        if (!shown) {
            throw new BadRequestException("Field '" + name + "' cannot be used in $aggregate");
        }
    }

    private static boolean isShown(FieldMetadata field) {
        if (!field.isSerializable() || field.isSensitive()) {
            return false;
        }
        for (AssociationColumn column : field.getAssociationColumns()) {
            if (!column.targetKeyField().isSerializable()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isLargeObject(FieldMetadata field) {
        return field.getColumnType() == ColumnType.BLOB || field.getColumnType() == ColumnType.CLOB;
    }

    private static int depth(HavingCondition condition) {
        if (condition instanceof HavingCondition.Combined group) {
            return 1 + group.parts().stream().mapToInt(AggregateValidator::depth).max().orElse(0);
        }
        return 0;
    }

    private static int count(HavingCondition condition) {
        return condition instanceof HavingCondition.Combined group
                ? group.parts().stream().mapToInt(AggregateValidator::count).sum()
                : 1;
    }
}

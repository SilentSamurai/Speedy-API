package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Expression;
import com.github.silent.samurai.speedy.interfaces.query.Identifier;
import com.github.silent.samurai.speedy.interfaces.query.Literal;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.query.VariableRef;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;

import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

public final class ConditionEvaluator {

    private ConditionEvaluator() {
    }

    /// What {@code condition} says about the row in {@code ctx}. The comparisons give the answer the SQL of
    /// the same condition gives, with one exception: an empty value counts as different from any other,
    /// so {@code $ne} and {@code $nin} are met by it.
    public static ConditionResult evaluate(Condition condition, ConditionContext ctx) {
        if (condition instanceof BinaryCondition c) {
            return evaluateBinary(c, ctx);
        }
        if (condition instanceof BooleanCondition c) {
            return evaluateBoolean(c, ctx);
        }
        return ConditionResult.UNDECIDED;
    }

    private static ConditionResult evaluateBinary(BinaryCondition c, ConditionContext ctx) {
        Expression expr = c.getExpression();
        if (!ctx.hasRow() || ConditionResolver.lacksValue(expr, ctx.variables())) {
            return ConditionResult.UNDECIDED;
        }
        QueryField field = c.getField();
        SpeedyEntity row = ctx.row();
        if (!row.has(field.getFieldMetadata())) {
            return ConditionResult.NOT_MET;
        }
        SpeedyValue value = valueIn(row, field);
        SpeedyValue rhs = resolveExpression(expr, ctx);
        if (!(expr instanceof Identifier)) {
            rhs = ComparedValue.of(rhs, ComparedValue.typeOf(field), c.getOperator());
        }
        if (comparesOrder(c.getOperator()) && !haveOrder(value, rhs)) {
            return ConditionResult.UNDECIDED;
        }
        return ConditionResult.of(isMet(c.getOperator(), value, rhs));
    }

    /// A number is neither below nor above a text. As texts, 1000000 would be less than 2000.
    private static boolean haveOrder(SpeedyValue value, SpeedyValue rhs) {
        if (isEmpty(value) || isEmpty(rhs)) {
            return true; // An answer of its own, see isMet.
        }
        Collection<SpeedyValue> others = rhs.isCollection() ? rhs.asCollection() : List.of(rhs);
        return others.stream().allMatch(other -> isEmpty(other) || other.isNumber() == value.isNumber());
    }

    private static boolean isMet(ConditionOperator op, SpeedyValue fieldValue, SpeedyValue rhs) {
        if ((comparesOrder(op) || op == ConditionOperator.PATTERN_MATCHING) && (isEmpty(fieldValue) || isEmpty(rhs))) {
            // An empty value is neither below nor above another one, and has no text.
            return false;
        }
        return switch (op) {
            case ISNULL -> isEmpty(fieldValue);
            case ISNOTNULL -> !isEmpty(fieldValue);
            case EQ -> PolicyValueEquals.equals(fieldValue, rhs);
            case NEQ -> !PolicyValueEquals.equals(fieldValue, rhs);
            case GT -> compare(fieldValue, rhs) > 0;
            case LT -> compare(fieldValue, rhs) < 0;
            case GTE -> compare(fieldValue, rhs) >= 0;
            case LTE -> compare(fieldValue, rhs) <= 0;
            case IN -> inCollection(fieldValue, rhs);
            case NOT_IN -> !inCollection(fieldValue, rhs);
            case BETWEEN -> between(fieldValue, rhs);
            case PATTERN_MATCHING -> patternMatch(fieldValue, rhs);
            default -> false;
        };
    }

    private static boolean isEmpty(SpeedyValue value) {
        return value == null || value.isNull();
    }

    private static boolean comparesOrder(ConditionOperator op) {
        return switch (op) {
            case GT, LT, GTE, LTE, BETWEEN -> true;
            default -> false;
        };
    }

    /// What {@code field} holds for {@code row}, which must have the field itself or, for a path such
    /// as {@code category.name}, the association. The fields of a path are those of the linked row;
    /// they are never looked up in {@code row}, which may have a field of the same name. A row that
    /// links to nothing has null in all of them. The association itself, as in {@code category}, stands
    /// for its foreign key, which is what a query compares too.
    private static SpeedyValue valueIn(SpeedyEntity row, QueryField field) {
        SpeedyValue value = row.get(field.getFieldMetadata());
        if (!field.isAssociated()) {
            return field.getFieldMetadata().isAssociation() && value != null && value.isObject()
                    ? SpeedyEntityUtil.foreignKeyOf(value.asObject(), field.getFieldMetadata())
                            .orElse(SpeedyNull.SPEEDY_NULL)
                    : value;
        }
        if (value == null || value.isNull()) {
            return SpeedyNull.SPEEDY_NULL;
        }
        FieldMetadata linkedField = field.getAssociatedFieldMetadata();
        if (!value.isObject() || !value.asObject().has(linkedField)) {
            // Never guess: no answer would be safe for both an Allow and a Deny.
            throw new IllegalStateException("The row linked by '" + field.getFieldMetadata().getOutputPropertyName()
                    + "' was not loaded, but a policy condition reads its field '"
                    + linkedField.getOutputPropertyName() + "'");
        }
        return value.asObject().get(linkedField);
    }

    private static ConditionResult evaluateBoolean(BooleanCondition c, ConditionContext ctx) {
        return c.getConditions().stream()
                .map(sub -> evaluate(sub, ctx))
                .reduce(c.getOperator() == ConditionOperator.OR ? ConditionResult::or : ConditionResult::and)
                .orElse(ConditionResult.MET);
    }

    private static SpeedyValue resolveExpression(Expression expr, ConditionContext ctx) {
        if (expr instanceof Literal l) {
            return l.value();
        }
        if (expr instanceof Identifier id) {
            return resolveIdentifier(id, ctx);
        }
        if (expr instanceof VariableRef vr) {
            return resolveVariable(vr, ctx);
        }
        return SpeedyNull.SPEEDY_NULL;
    }

    private static SpeedyValue resolveIdentifier(Identifier id, ConditionContext ctx) {
        if (!ctx.hasRow()) {
            return SpeedyNull.SPEEDY_NULL;
        }
        SpeedyEntity row = ctx.row();
        if (row.has(id.field().getFieldMetadata())) {
            return valueIn(row, id.field());
        }
        return SpeedyNull.SPEEDY_NULL;
    }

    private static SpeedyValue resolveVariable(VariableRef vr, ConditionContext ctx) {
        return ctx.variables().get(vr.name());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compare(SpeedyValue a, SpeedyValue b) {
        if (a.isNumber() && b.isNumber()) {
            return PolicyValueEquals.compareNumbers(a, b);
        }
        Comparable left = toComparable(a);
        Comparable right = toComparable(b);
        if (left == null || right == null) {
            return textOf(a).compareTo(textOf(b));
        }
        try {
            return left.compareTo(right);
        } catch (ClassCastException e) {
            return textOf(a).compareTo(textOf(b));
        }
    }

    private static Comparable<?> toComparable(SpeedyValue v) {
        return switch (v.getValueType()) {
            case INT, ENUM_ORD -> v.asInt();
            case FLOAT -> v.asDouble();
            case TEXT, ENUM -> v.asText();
            case DATE -> v.asDate();
            case DATE_TIME -> v.asDateTime();
            case TIME -> v.asTime();
            case ZONED_DATE_TIME -> v.asZonedDateTime().toInstant();
            case BOOL -> v.asBoolean();
            default -> null;
        };
    }

    private static boolean inCollection(SpeedyValue value, SpeedyValue rhs) {
        if (rhs == null) {
            return false;
        }
        // As in a query, a single value is a list of one.
        Collection<SpeedyValue> items = rhs.isCollection() ? rhs.asCollection() : List.of(rhs);
        for (SpeedyValue item : items) {
            if (PolicyValueEquals.equals(value, item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean between(SpeedyValue value, SpeedyValue rhs) {
        List<SpeedyValue> bounds = List.copyOf(rhs.asCollection());
        return isMet(ConditionOperator.GTE, value, bounds.get(0)) && isMet(ConditionOperator.LTE, value, bounds.get(1));
    }

    private static boolean patternMatch(SpeedyValue value, SpeedyValue rhs) {
        String text = textOf(value);
        String pattern = textOf(rhs);
        String regex = globToRegex(pattern);
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text).matches();
    }

    private static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                case '.', '(', ')', '[', ']', '{', '}', '\\', '^', '$', '|', '+' ->
                        sb.append('\\').append(c);
                default -> sb.append(c);
            }
        }
        sb.append('$');
        return sb.toString();
    }

    private static String textOf(SpeedyValue v) {
        if (v == null || v.isNull()) {
            return "";
        }
        return switch (v.getValueType()) {
            case TEXT, ENUM -> v.asText();
            case INT, ENUM_ORD -> String.valueOf(v.asInt());
            case FLOAT -> String.valueOf(v.asDouble());
            case BOOL -> String.valueOf(v.asBoolean());
            case DATE -> String.valueOf(v.asDate());
            case DATE_TIME -> String.valueOf(v.asDateTime());
            case TIME -> String.valueOf(v.asTime());
            case ZONED_DATE_TIME -> String.valueOf(v.asZonedDateTime());
            case NULL -> "";
            case OBJECT, COLLECTION -> String.valueOf(v);
        };
    }
}

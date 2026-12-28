package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Expression;
import com.github.silent.samurai.speedy.interfaces.query.Literal;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.query.VariableRef;
import com.github.silent.samurai.speedy.models.SpeedyBoolean;
import com.github.silent.samurai.speedy.models.SpeedyCollection;
import com.github.silent.samurai.speedy.models.conditions.BinaryConditionImpl;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ConditionResolver {

    private ConditionResolver() {
    }

    /// Replaces the variables in {@code condition} by their values, and gives every value the type of the
    /// field it is compared with. Fails if a variable is not set.
    public static Condition resolve(Condition condition, Map<String, SpeedyValue> variables)
            throws SpeedyHttpException {
        return resolve(condition, variables, null);
    }

    /// The same, but puts {@code undecided} in the place of every comparison that {@link #lacksValue},
    /// so that the rest of the condition still counts.
    static Condition resolve(Condition condition, Map<String, SpeedyValue> variables, Condition undecided)
            throws SpeedyHttpException {
        if (condition instanceof BinaryCondition c) {
            return undecided != null && lacksValue(c.getExpression(), variables)
                    ? undecided
                    : resolveBinary(c, variables);
        }
        if (condition instanceof BooleanCondition c) {
            return resolveBoolean(c, variables, undecided);
        }
        return condition;
    }

    /// Whether the right-hand side of a comparison in a policy condition has no value: a variable that is
    /// not set, or a list with a variable in it. Variables are not supported there, and taking
    /// {@code ${name}} for the text it is would give a wrong answer without anybody noticing.
    static boolean lacksValue(Expression expression, Map<String, SpeedyValue> variables) {
        if (expression instanceof VariableRef variable) {
            return !variables.containsKey(variable.name());
        }
        return expression instanceof Literal literal && literal.value().isCollection()
                && literal.value().asCollection().stream()
                        .anyMatch(item -> item.isText() && VariableRef.parse(item.asText()).isPresent());
    }

    private static Condition resolveBinary(BinaryCondition c, Map<String, SpeedyValue> variables)
            throws SpeedyHttpException {
        Expression resolved = resolveExpression(c.getExpression(), variables);
        boolean comparesValue = switch (c.getOperator()) {
            case ISNULL, ISNOTNULL, PATTERN_MATCHING -> false;
            default -> true;
        };
        if (comparesValue && resolved instanceof Literal literal) {
            return withTypedValue(c, literal.value());
        }
        return resolved == c.getExpression() ? c : new BinaryConditionImpl(c.getField(), c.getOperator(), resolved);
    }

    private static Condition withTypedValue(BinaryCondition c, SpeedyValue written) throws SpeedyHttpException {
        ConditionOperator operator = c.getOperator();
        FieldMetadata type = ComparedValue.typeOf(c.getField());
        SpeedyValue value = ComparedValue.of(written, type, operator);
        if (value.isCollection() && operator != ConditionOperator.BETWEEN && !ComparedValue.fits(value, type)) {
            List<SpeedyValue> possible = value.asCollection().stream()
                    .filter(item -> ComparedValue.fits(item, type)).toList();
            if (!possible.isEmpty()) {
                value = new SpeedyCollection(possible);
            }
        }
        if (ComparedValue.fits(value, type)) {
            return new BinaryConditionImpl(c.getField(), operator, new Literal(value));
        }
        // No row has this value, so every row that has one differs from it.
        return operator == ConditionOperator.NEQ || operator == ConditionOperator.NOT_IN
                ? isSet(c.getField(), true)
                : noRow(c.getField());
    }

    /// A condition no row meets, made of operators every backend has: no field is both null and not null.
    static Condition noRow(QueryField field) throws SpeedyHttpException {
        BooleanCondition contradiction = new BooleanConditionImpl(ConditionOperator.AND);
        contradiction.addSubCondition(isSet(field, false));
        contradiction.addSubCondition(isSet(field, true));
        return contradiction;
    }

    private static Condition isSet(QueryField field, boolean isSet) throws SpeedyHttpException {
        return new BinaryConditionImpl(field, isSet ? ConditionOperator.ISNOTNULL : ConditionOperator.ISNULL,
                new Literal(new SpeedyBoolean(true)));
    }

    private static Condition resolveBoolean(BooleanCondition c, Map<String, SpeedyValue> variables,
                                            Condition undecided) throws SpeedyHttpException {
        List<Condition> resolved = new ArrayList<>();
        boolean changed = false;
        for (Condition sub : c.getConditions()) {
            Condition r = resolve(sub, variables, undecided);
            resolved.add(r);
            if (r != sub) {
                changed = true;
            }
        }
        if (!changed) {
            return c;
        }
        BooleanConditionImpl group = new BooleanConditionImpl(c.getOperator());
        resolved.forEach(group::addSubCondition);
        return group;
    }

    private static Expression resolveExpression(Expression expr, Map<String, SpeedyValue> variables)
            throws BadRequestException {
        if (expr instanceof VariableRef vr) {
            if (!variables.containsKey(vr.name())) {
                throw new BadRequestException("Unresolvable variable reference: ${" + vr.name() + "}");
            }
            return new Literal(variables.get(vr.name()));
        }
        return expr;
    }
}

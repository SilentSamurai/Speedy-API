package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Identifier;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;

import java.util.ArrayList;
import java.util.List;

/// The fields whose stored values decide a condition's outcome.
///
/// A comparison reads both of its sides: in {@code name > $description} the {@code $description}
/// operand is as much an input as {@code name}, and the result discloses something about each. Every
/// check that asks "may this caller learn about the fields used here?" goes through this one
/// traversal, so none of them can account for the left-hand side only.
public final class ConditionFields {

    private ConditionFields() {
    }

    /// Fields on either side of every comparison in {@code condition}, in encounter order. A field
    /// reached through an association comes with that association, because a check on one usually has
    /// to cover the other too. Literals and {@code ${variable}} operands read no field. Empty for a
    /// {@code null} condition.
    public static List<QueryField> pathsIn(Condition condition) {
        List<QueryField> paths = new ArrayList<>();
        collect(condition, paths);
        return paths;
    }

    private static void collect(Condition condition, List<QueryField> out) {
        if (condition instanceof BooleanCondition group) {
            for (Condition sub : group.getConditions()) {
                collect(sub, out);
            }
        } else if (condition instanceof BinaryCondition comparison) {
            out.add(comparison.getField());
            if (comparison.getExpression() instanceof Identifier reference) {
                out.add(reference.field());
            }
        }
    }
}

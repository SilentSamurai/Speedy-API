package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Identifier;

import java.util.LinkedHashSet;
import java.util.Set;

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
    /// reached through an association is reported as the associated entity's field. Literals and
    /// {@code ${variable}} operands read no field. Empty for a {@code null} condition.
    public static Set<FieldMetadata> referencedBy(Condition condition) {
        Set<FieldMetadata> fields = new LinkedHashSet<>();
        collect(condition, fields);
        return fields;
    }

    private static void collect(Condition condition, Set<FieldMetadata> out) {
        if (condition instanceof BooleanCondition group) {
            for (Condition sub : group.getConditions()) {
                collect(sub, out);
            }
        } else if (condition instanceof BinaryCondition comparison) {
            out.add(comparison.getField().getMetadataForParsing());
            if (comparison.getExpression() instanceof Identifier reference) {
                out.add(reference.field().getMetadataForParsing());
            }
        }
    }
}

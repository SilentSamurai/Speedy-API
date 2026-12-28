package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.enums.ConditionOperator;

import java.math.BigDecimal;
import java.util.List;

/// A condition on the calculated numbers of a group, which decides whether the group is returned.
public sealed interface HavingCondition {

    /// @param name the {@link Aggregate#name()} to compare
    record Compare(String name, ConditionOperator operator, BigDecimal value) implements HavingCondition {
    }

    /// @param operator {@link ConditionOperator#AND} or {@link ConditionOperator#OR}
    record Combined(ConditionOperator operator, List<HavingCondition> parts) implements HavingCondition {
        public Combined {
            parts = List.copyOf(parts);
        }
    }
}

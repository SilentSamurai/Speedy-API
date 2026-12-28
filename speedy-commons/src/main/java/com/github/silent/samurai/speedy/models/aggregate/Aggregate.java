package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;

/// One number to calculate per group.
///
/// @param name  the name the caller gave it, which the response, {@code $having} and {@code $orderBy} use
/// @param field {@code null} for a {@link AggregateFunction#COUNT} of the rows
public record Aggregate(String name, AggregateFunction function, QueryField field) {
}

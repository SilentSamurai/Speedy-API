package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.models.SpeedyEntity;

import java.math.BigDecimal;
import java.util.Map;

/// One group.
///
/// @param group  holds the fields that were grouped by and no others. A field of a linked entity is in an
///               entity of its own, as in {@code category: {name}}
/// @param totals the calculated numbers by name, {@code null} where there was nothing to calculate with
public record AggregateRow(SpeedyEntity group, Map<String, BigDecimal> totals) {
}

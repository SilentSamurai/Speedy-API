package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.enums.OrderByOperator;

/// @param name the {@link Aggregate#name()} or {@link GroupField#name()} of what to sort by
public record SortKey(String name, OrderByOperator direction) {
}

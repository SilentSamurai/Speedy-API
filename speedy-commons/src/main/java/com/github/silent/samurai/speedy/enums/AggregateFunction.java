package com.github.silent.samurai.speedy.enums;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;

import java.util.Arrays;
import java.util.stream.Collectors;

/// What {@code $aggregate} can calculate over the rows of a group.
public enum AggregateFunction {
    /// Without a field the rows of the group, with one the rows that have a value in it.
    COUNT("count"),
    /// The different values of a field. Empty values do not count.
    COUNT_DISTINCT("countDistinct"),
    SUM("sum"),
    AVG("avg"),
    MIN("min"),
    MAX("max");

    private final String wireName;

    AggregateFunction(String wireName) {
        this.wireName = wireName;
    }

    public static AggregateFunction fromWireName(String name) throws BadRequestException {
        for (AggregateFunction function : values()) {
            if (function.wireName.equalsIgnoreCase(name)) {
                return function;
            }
        }
        throw new BadRequestException("Unknown function '" + name + "'; use one of " + Arrays.stream(values())
                .map(AggregateFunction::wireName).collect(Collectors.joining(", ")));
    }

    /// The name used in requests.
    public String wireName() {
        return wireName;
    }

    /// Whether the function calculates with the values and therefore needs a number.
    public boolean needsNumber() {
        return this != COUNT && this != COUNT_DISTINCT;
    }
}

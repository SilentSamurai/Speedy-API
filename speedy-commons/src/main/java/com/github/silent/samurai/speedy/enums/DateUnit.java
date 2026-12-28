package com.github.silent.samurai.speedy.enums;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/// The length of the periods a date is grouped by.
public enum DateUnit {
    /// Needs a time, so not for a plain date.
    HOUR,
    DAY,
    /// Starts on Monday, as in ISO 8601.
    WEEK,
    MONTH,
    QUARTER,
    YEAR;

    public static DateUnit fromWireName(String name) throws BadRequestException {
        for (DateUnit unit : values()) {
            if (unit.name().equalsIgnoreCase(name)) {
                return unit;
            }
        }
        throw new BadRequestException("Unknown unit '" + name + "'; use one of " + Arrays.stream(values())
                .map(DateUnit::wireName).collect(Collectors.joining(", ")));
    }

    /// The name used in requests.
    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }
}

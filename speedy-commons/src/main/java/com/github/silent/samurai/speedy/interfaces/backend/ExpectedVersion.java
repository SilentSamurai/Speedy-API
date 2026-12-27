package com.github.silent.samurai.speedy.interfaces.backend;

import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;

import java.util.Objects;

/// The version a row must still carry for a write to go through — the stored {@code @SpeedyETag}
/// value that an {@code If-Match} header was matched against.
///
/// Passed down to the backend so the comparison happens inside the write itself. Comparing first and
/// writing afterwards leaves a gap in which another request can change the row, and the write would
/// then silently overwrite that change.
public record ExpectedVersion(FieldMetadata field, SpeedyValue value) {

    public ExpectedVersion {
        Objects.requireNonNull(field, "field must not be null");
        Objects.requireNonNull(value, "value must not be null");
    }
}

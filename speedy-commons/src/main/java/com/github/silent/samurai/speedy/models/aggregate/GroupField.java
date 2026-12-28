package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.enums.DateUnit;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;

/// One field the rows are grouped by.
///
/// @param unit for a date, the period it is cut to; {@code null} to group by the value itself
public record GroupField(QueryField field, DateUnit unit) {

    /// The path of the field, as in {@code status} or {@code category.name}.
    public String name() {
        return name(field);
    }

    public static String name(QueryField field) {
        String own = field.getFieldMetadata().getOutputPropertyName();
        return field.isAssociated() ? own + "." + field.getAssociatedFieldMetadata().getOutputPropertyName() : own;
    }
}

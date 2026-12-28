package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.models.SpeedyBoolean;
import com.github.silent.samurai.speedy.models.SpeedyCollection;
import com.github.silent.samurai.speedy.models.SpeedyDate;
import com.github.silent.samurai.speedy.models.SpeedyDateTime;
import com.github.silent.samurai.speedy.models.SpeedyDouble;
import com.github.silent.samurai.speedy.models.SpeedyInt;
import com.github.silent.samurai.speedy.models.SpeedyText;
import com.github.silent.samurai.speedy.models.SpeedyTime;
import com.github.silent.samurai.speedy.models.SpeedyZonedDateTime;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/// The value a field is compared with in a rule, in the type of that field.
///
/// Rules are written by hand and variables come from a login, so a number may arrive as a text, and a
/// limit for a decimal field without decimals. A loaded row and a query both use the value from here.
/// With the value as it is written, each would convert it in its own way and decide differently.
final class ComparedValue {

    private ComparedValue() {
    }

    /// The metadata that says what {@code field} holds. An association holds the key it links to.
    static FieldMetadata typeOf(QueryField field) {
        FieldMetadata type = field.isAssociated() ? field.getAssociatedFieldMetadata() : field.getFieldMetadata();
        while (type.isAssociation() && !type.isCollection() && !type.isCompositeAssociation()) {
            type = type.getAssociatedFieldMetadata();
        }
        return type;
    }

    /// {@code value} in the type of the field, or unchanged if the field cannot hold it.
    static SpeedyValue of(SpeedyValue value, FieldMetadata type, ConditionOperator operator) {
        if (value == null) {
            return null;
        }
        if (value.isCollection()) {
            List<SpeedyValue> items = new ArrayList<>();
            for (SpeedyValue item : value.asCollection()) {
                items.add(of(item, type, operatorFor(items.size(), operator)));
            }
            return new SpeedyCollection(items);
        }
        if (!value.isValue() || value.isNull() || operator == ConditionOperator.PATTERN_MATCHING) {
            return value;
        }
        try {
            return switch (type.getValueType()) {
                case INT, ENUM_ORD -> wholeNumber(value, operator);
                case FLOAT -> decimal(value);
                case TEXT, ENUM -> text(value, type);
                case BOOL -> value.isText() && List.of("true", "false").contains(value.asText())
                        ? new SpeedyBoolean(Boolean.valueOf(value.asText())) : value;
                case DATE -> value.isText() ? new SpeedyDate(LocalDate.parse(value.asText())) : value;
                case TIME -> value.isText() ? new SpeedyTime(LocalTime.parse(value.asText())) : value;
                case DATE_TIME -> value.isText() ? new SpeedyDateTime(LocalDateTime.parse(value.asText())) : value;
                case ZONED_DATE_TIME ->
                        value.isText() ? new SpeedyZonedDateTime(ZonedDateTime.parse(value.asText())) : value;
                case NULL, OBJECT, COLLECTION -> value;
            };
        } catch (IllegalArgumentException | ArithmeticException | DateTimeException e) {
            return value;
        }
    }

    /// Whether the field can hold {@code value}, as {@link #of} returned it, or all values of a list. If
    /// not, no row has it.
    static boolean fits(SpeedyValue value, FieldMetadata type) {
        if (value.isCollection()) {
            return value.asCollection().stream().allMatch(item -> fits(item, type));
        }
        if (!value.isValue() || value.isNull()) {
            return true;
        }
        return switch (type.getValueType()) {
            case INT, ENUM_ORD -> value.isInt() || value.isEnumOrd();
            case TEXT, ENUM -> (value.isText() || value.isEnum())
                    && (type.getColumnType() != ColumnType.UUID || isUuid(value.asText()));
            case NULL, OBJECT, COLLECTION -> true;
            default -> value.getValueType() == type.getValueType();
        };
    }

    /// {@code $between} is "at least the first and at most the second".
    private static ConditionOperator operatorFor(int position, ConditionOperator operator) {
        if (operator != ConditionOperator.BETWEEN) {
            return operator;
        }
        return position == 0 ? ConditionOperator.GTE : ConditionOperator.LTE;
    }

    /// Rounds a limit such that the same whole numbers are below and above it: less than 5.5 is less
    /// than 6, and more than 5.5 is more than 5.
    private static SpeedyValue wholeNumber(SpeedyValue value, ConditionOperator operator) {
        if (value.isDouble()) {
            RoundingMode rounding = switch (operator) {
                case LT, GTE -> RoundingMode.CEILING;
                case GT, LTE -> RoundingMode.FLOOR;
                default -> RoundingMode.UNNECESSARY;
            };
            return new SpeedyInt(BigDecimal.valueOf(value.asDouble()).setScale(0, rounding).longValueExact());
        }
        if (value.isText()) {
            long number = Long.parseLong(value.asText());
            // The user "05" is not the user 5.
            return String.valueOf(number).equals(value.asText()) ? new SpeedyInt(number) : value;
        }
        return value;
    }

    private static SpeedyValue decimal(SpeedyValue value) {
        if (value.isInt() || value.isEnumOrd()) {
            return new SpeedyDouble(value.asInt().doubleValue());
        }
        return value.isText() ? new SpeedyDouble(new BigDecimal(value.asText()).doubleValue()) : value;
    }

    private static SpeedyValue text(SpeedyValue value, FieldMetadata type) {
        if (type.getColumnType() == ColumnType.UUID && value.isText() && isUuid(value.asText())) {
            return new SpeedyText(UUID.fromString(value.asText()).toString());
        }
        return value.isText() || value.isEnum() ? value : new SpeedyText(PolicyValueEquals.textOf(value));
    }

    private static boolean isUuid(String text) {
        try {
            return UUID.fromString(text).toString().equalsIgnoreCase(text);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}

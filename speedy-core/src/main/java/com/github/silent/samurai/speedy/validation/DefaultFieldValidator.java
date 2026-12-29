package com.github.silent.samurai.speedy.validation;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.validation.rules.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Encapsulates the **default** entity/field validation logic that is applied when
 * no custom {@link com.github.silent.samurai.speedy.interfaces.ISpeedyCustomValidation}
 * is registered for the target entity.
 * <p>
 * This class was extracted from {@code ValidationProcessor} to isolate
 * responsibility and to make the high-level workflow easier to understand,
 * test and extend.
 * <p>
 * The class is stateless and therefore thread-safe; rule instances are kept
 * in an immutable list.
 */
public class DefaultFieldValidator {

    /**
     * Built-in rule set. The list can be overridden via the constructor for
     * testing or future extensibility.
     */
    private static final List<FieldRule> DEFAULT_RULES = List.of(
            new CollectionRule(),
            new AssociationRule(),
            new EnumRule(),
            new TypeCompatibilityRule(),
            new NonAssociationObjectRule(),
            new FieldMetadataSpecificRule()
    );

    private final List<FieldRule> fieldRules;

    public DefaultFieldValidator() {
        this.fieldRules = DEFAULT_RULES;
    }

    /* ---------------------------------------------------------------------- */
    /* Public API                                                             */
    /* ---------------------------------------------------------------------- */

    private static void throwIfErrors(List<String> errors) throws BadRequestException {
        if (!errors.isEmpty()) {
            throw new BadRequestException(String.join(" | ", errors));
        }
    }

    /// Checks the values against constraints the *schema* declares, as opposed to the business rules
    /// in the rule set above. Kept separate because a custom validator may replace the default rules
    /// entirely, and a value that cannot fit its column is not something an application should be
    /// able to opt out of — it is a storage fact, not a policy.
    ///
    /// Today that is column width and the range of an integer column. Most databases enforce the width
    /// themselves, so Speedy never had to; SQLite does not enforce VARCHAR length at all, so without this
    /// check the same over-long value is rejected on one backend and accepted on another. A number that is
    /// too large never reaches the database as it is: the query builder cuts it to the column type.
    public void validateSchemaConstraints(EntityMetadata entityMetadata, SpeedyEntity entity)
            throws BadRequestException {
        List<String> errors = new ArrayList<>();
        for (FieldMetadata fieldMetadata : entityMetadata.getAllFields()) {
            if (!entity.has(fieldMetadata)) {
                continue;
            }
            checkMaxLength(fieldMetadata, entity.get(fieldMetadata), errors);
            checkNumericPrecision(fieldMetadata, entity.get(fieldMetadata), errors);
            checkIntegerRange(fieldMetadata, entity.get(fieldMetadata), fieldMetadata.getOutputPropertyName(), errors);
        }
        throwIfErrors(errors);
    }

    private static void checkMaxLength(FieldMetadata fieldMetadata, SpeedyValue value, List<String> errors) {
        int maxLength = fieldMetadata.getMaxLength();
        if (maxLength <= 0 || value == null || value instanceof SpeedyNull || !value.isText()) {
            return;
        }
        int length = value.asText().length();
        if (length > maxLength) {
            errors.add(fieldMetadata.getOutputPropertyName()
                    + " must be at most " + maxLength + " characters, got " + length);
        }
    }

    /// An association stores the key it links to, so the limits of that key apply.
    private static void checkIntegerRange(FieldMetadata fieldMetadata, SpeedyValue value, String name, List<String> errors) {
        if (value instanceof SpeedyEntity linked) {
            for (KeyFieldMetadata keyField : linked.getMetadata().getKeyFields()) {
                if (linked.has(keyField)) {
                    checkIntegerRange(keyField, linked.get(keyField), name + "." + keyField.getOutputPropertyName(), errors);
                }
            }
            return;
        }
        if (value == null || !value.isInt() || fieldMetadata.getColumnType() == null) {
            return;
        }
        long number = value.asInt();
        long max = switch (fieldMetadata.getColumnType()) {
            case INTEGER -> Integer.MAX_VALUE;
            case SMALLINT -> Short.MAX_VALUE;
            default -> Long.MAX_VALUE;
        };
        if (number > max || number < -max - 1) {
            errors.add("%s must be between %d and %d, got %d".formatted(name, -max - 1, max, number));
        }
    }

    /// The digit counts the column is declared with. The arithmetic matches {@code DigitsRule}'s,
    /// but the bound comes from the schema rather than from a `@Digits` rule, so it holds even for an
    /// entity whose custom validator replaces the default rules.
    private static void checkNumericPrecision(FieldMetadata fieldMetadata, SpeedyValue value, List<String> errors) {
        int precision = fieldMetadata.getPrecision();
        int scale = fieldMetadata.getScale();
        if (precision <= 0 || value == null || value instanceof SpeedyNull || !value.isNumber()) {
            return;
        }
        BigDecimal number = (value.isDouble()
                ? BigDecimal.valueOf(value.asDouble())
                : BigDecimal.valueOf(value.asInt())).stripTrailingZeros();
        int integerDigits = number.precision() - number.scale();
        int fractionDigits = Math.max(number.scale(), 0);
        if (integerDigits > precision - scale || fractionDigits > scale) {
            errors.add(String.format("%s must fit numeric(%d,%d), got %d integer and %d fraction digits",
                    fieldMetadata.getOutputPropertyName(), precision, scale, integerDigits, fractionDigits));
        }
    }

    public void validateCreate(EntityMetadata entityMetadata, SpeedyEntity entity)
            throws BadRequestException {
        validate(entityMetadata, entity, true);
    }

    public void validateUpdate(EntityMetadata entityMetadata, SpeedyEntity entity)
            throws BadRequestException {
        validate(entityMetadata, entity, false);
    }

    /// Full-replace (PUT) validation: the payload is the complete representation, so required
    /// fields are enforced exactly like create ({@code enforceRequired = true}).
    public void validateReplace(EntityMetadata entityMetadata, SpeedyEntity entity)
            throws BadRequestException {
        validate(entityMetadata, entity, true);
    }

    /* ---------------------------------------------------------------------- */
    /* Internal helpers                                                       */
    /* ---------------------------------------------------------------------- */

    public void validateEntityKey(EntityMetadata entityMetadata, SpeedyEntityKey entityKey)
            throws BadRequestException {
        List<String> errors = new ArrayList<>();

        for (KeyFieldMetadata keyField : entityMetadata.getKeyFields()) {
            if (keyField.shouldGenerateKey()) continue; // auto-generated key

            if (!entityKey.has(keyField)) {
                errors.add("missing key field " + keyField.getOutputPropertyName());
                continue;
            }

            SpeedyValue val = entityKey.get(keyField);
            if (val == null || val instanceof SpeedyNull || val.isEmpty()) {
                errors.add("key field " + keyField.getOutputPropertyName() + " cannot be null or empty");
            }
        }

        throwIfErrors(errors);
    }

    private void validate(EntityMetadata entityMetadata,
                          SpeedyEntity entity,
                          boolean enforceRequired) throws BadRequestException {

        List<String> errors = new ArrayList<>();

        for (FieldMetadata field : entityMetadata.getAllFields()) {
            boolean requiredField = (field.isRequired() || !field.isNullable())
                    && !field.isAutoGenerated();

            boolean hasValue = entity.has(field);

            // 1. Missing required value — only enforced on creation (full payload expected).
            if (enforceRequired && requiredField && !hasValue) {
                errors.add(field.getOutputPropertyName() + " is required");
                continue;
            }

            // 2. Invalid value for a required field that is present in the payload.
            //    - CREATE: reject null / SpeedyNull / empty (a full payload is expected).
            //    - UPDATE: an absent field is materialised here as null, so only reject an explicitly
            //      supplied *non-null* empty value (e.g. ""). This keeps partial updates working while
            //      still preventing a required field from being blanked out.
            if (requiredField && hasValue) {
                SpeedyValue value = entity.get(field);
                boolean nullOrEmpty = value == null || value instanceof SpeedyNull || value.isEmpty();
                boolean explicitNonNullEmpty = value != null && !(value instanceof SpeedyNull) && value.isEmpty();
                if (enforceRequired ? nullOrEmpty : explicitNonNullEmpty) {
                    errors.add(field.getOutputPropertyName() + " cannot be null or empty");
                    continue;
                }
            }

            // 3. Optional field supplied – run lightweight checks -------------
            if (hasValue) {
                SpeedyValue value = entity.get(field);
                // Skip null/empty values for optional fields
                if (value != null && !(value instanceof SpeedyNull) && !value.isEmpty()) {
                    validateOptional(field, value, errors);
                }
            }
        }

        throwIfErrors(errors);
    }

    /**
     * Applies composable, lightweight rules to an optional (non-required)
     * field for which a value was provided.
     */
    private void validateOptional(FieldMetadata fieldMetadata, SpeedyValue value, List<String> errors) {
        for (FieldRule rule : fieldRules) {
            rule.validate(fieldMetadata, value, errors);
        }
    }
}

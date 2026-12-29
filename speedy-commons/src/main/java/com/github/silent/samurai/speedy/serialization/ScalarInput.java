package com.github.silent.samurai.speedy.serialization;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.models.SpeedyBoolean;
import com.github.silent.samurai.speedy.models.SpeedyDouble;
import com.github.silent.samurai.speedy.models.SpeedyInt;

import java.math.BigDecimal;
import java.util.Locale;

/// The numbers and booleans of a request, decided the same way for every wire format and for URLs.
///
/// A text is accepted if it says exactly such a value ({@code "42"}, {@code "true"}). Everything else is
/// refused: the parsers underneath have a default instead, and would save 0 for {@code "abc"}, 1 for 1.5
/// and false for {@code "yes"}.
public final class ScalarInput {

    /// The limit that Jackson has for numbers too. Reading a much longer one takes noticeable time.
    private static final int MAX_NUMBER_LENGTH = 1000;

    private ScalarInput() {
    }

    public static SpeedyInt wholeNumber(BigDecimal number, FieldMetadata field) throws BadRequestException {
        try {
            return new SpeedyInt(number.longValueExact());
        } catch (ArithmeticException e) {
            throw refused(field, "a whole number of at most 64 bits");
        }
    }

    public static SpeedyDouble decimal(double number, FieldMetadata field) throws BadRequestException {
        if (!Double.isFinite(number)) {
            throw refused(field, "a number of at most 64 bits");
        }
        return new SpeedyDouble(number);
    }

    public static BigDecimal number(String text, FieldMetadata field) throws BadRequestException {
        try {
            return parse(text);
        } catch (NumberFormatException e) {
            throw refused(field, "a number");
        }
    }

    /// A whole number that belongs to no field, such as the {@code $size} of a page.
    public static int intValue(String text) throws BadRequestException {
        try {
            return parse(text).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new BadRequestException("expected a whole number of at most 32 bits");
        }
    }

    private static BigDecimal parse(String text) {
        String number = text.strip();
        if (number.length() > MAX_NUMBER_LENGTH) {
            throw new NumberFormatException("too long");
        }
        return new BigDecimal(number);
    }

    public static SpeedyBoolean bool(String text, FieldMetadata field) throws BadRequestException {
        return switch (text.strip().toLowerCase(Locale.ROOT)) {
            case "true", "1" -> new SpeedyBoolean(true);
            case "false", "0" -> new SpeedyBoolean(false);
            default -> throw refused(field, "true or false");
        };
    }

    /// Without the cause, because an application may have a handler for it that hides this message.
    private static BadRequestException refused(FieldMetadata field, String expected) {
        return new BadRequestException(field.getOutputPropertyName() + " must be " + expected);
    }
}

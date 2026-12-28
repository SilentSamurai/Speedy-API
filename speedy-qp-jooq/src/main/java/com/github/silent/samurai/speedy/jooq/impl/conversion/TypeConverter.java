package com.github.silent.samurai.speedy.jooq.impl.conversion;

import com.github.silent.samurai.speedy.conversion.codec.Codec;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.EnumMode;
import com.github.silent.samurai.speedy.enums.ValueType;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.jooq.impl.Dialects;
import com.github.silent.samurai.speedy.jooq.impl.dialect.DefaultDialect;
import com.github.silent.samurai.speedy.models.*;
import org.jooq.SQLDialect;

import java.util.Optional;

/// Converts between JDBC column values and {@link SpeedyValue} by routing on
/// {@link ValueType} and {@link ColumnType} and delegating the actual
/// type conversions to codecs looked up from a {@link DefaultDialect}.
///
/// This is the DB-side walker, analogous to {@link com.github.silent.samurai.speedy.conversion.walker.java.JavaToSpeedy}
/// and {@link com.github.silent.samurai.speedy.conversion.walker.java.SpeedyToJava} for the Java side.
/// The dialect-dependent choice of encode carrier type and codec set is owned by the
/// {@link DefaultDialect}, so this walker contains no dialect branching.
///
/// @see DefaultDialect
public class TypeConverter {

    private final DefaultDialect dialect;

    public TypeConverter(DefaultDialect dialect) {
        this.dialect = dialect;
    }

    /// Dialect-agnostic default converter ({@link SQLDialect#DEFAULT}). Suitable for tests that don't
    /// exercise dialect-specific encoding; production wiring passes the real dialect.
    public static TypeConverter defaults() {
        return defaults(SQLDialect.DEFAULT);
    }

    /// Converter for {@code dialect}, so encoded column values are dialect-correct (e.g.
    /// {@code LocalDateTime} for zoned timestamps on MySQL/MariaDB).
    public static TypeConverter defaults(SQLDialect dialect) {
        return new TypeConverter(Dialects.forJooq(dialect));
    }

    private Object encode(ColumnType col, SpeedyValue sv) {
        if (sv == null || sv instanceof SpeedyNull) return null;
        Class<?> targetType = dialect.encodeCarrier(col);
        if (targetType == null) return null;
        Codec<?> codec = dialect.findCodec(col, targetType);
        if (codec != null) {
            return codec.safeEncode(sv);
        }
        return null;
    }

    private SpeedyValue decodeOrThrow(ColumnType columnType, Object instance) {
        Codec<?> codec = dialect.findCodec(columnType, instance.getClass());
        if (codec == null) {
            throw new RuntimeException("No codec registered for " + columnType + " from " + instance.getClass());
        }
        return codec.safeDecode(instance);
    }

    private Object encodeOrThrow(ColumnType columnType, SpeedyValue speedyValue) {
        Class<?> targetType = dialect.encodeCarrier(columnType);
        if (targetType == null) {
            throw new RuntimeException("No default encode type for " + columnType);
        }
        Codec<?> codec = dialect.findCodec(columnType, targetType);
        if (codec == null) {
            throw new RuntimeException("No codec registered for " + columnType + " -> " + targetType);
        }
        return codec.safeEncode(speedyValue);
    }

    private static Optional<DynamicEnum.Storage> enumStorage(FieldMetadata fieldMetadata) {
        return fieldMetadata.isEnum() ? fieldMetadata.getDynamicEnum().storage() : Optional.empty();
    }

    /// Whether the column holds something else than what clients see.
    private static boolean isTranslatedEnum(FieldMetadata fieldMetadata) {
        return fieldMetadata.isEnum() && (enumStorage(fieldMetadata).isPresent()
                || fieldMetadata.getStoredEnumMode() != fieldMetadata.getOperationalEnumMode());
    }

    /// Rules and URLs carry an enum as a plain number or text, so only what the value says counts, not
    /// its type. {@code PolicyValueEquals} compares it with a loaded row in the same way.
    ///
    /// @return null, which compares equal to nothing, if no row can have the value
    private Object encodeEnum(SpeedyValue speedyValue, FieldMetadata fieldMetadata) {
        String seenByClients = switch (speedyValue.getValueType()) {
            case INT, ENUM_ORD -> String.valueOf(speedyValue.asInt());
            case TEXT, ENUM -> speedyValue.asText();
            default -> null;
        };
        if (seenByClients == null) {
            return null;
        }
        if (isTranslatedEnum(fieldMetadata)) {
            return findVariant(seenByClients, fieldMetadata)
                    .map(variant -> toStoredEnum(variant, fieldMetadata))
                    .orElse(null);
        }
        // Not only variants: a rule may ask for less than the number after the last one.
        if (fieldMetadata.getStoredEnumMode() == EnumMode.STRING) {
            return encodeEnumName(seenByClients, fieldMetadata.getColumnType());
        }
        try {
            return encodeEnumCode(Long.valueOf(seenByClients), fieldMetadata.getColumnType());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Optional<DynamicEnum.Variant> findVariant(String seenByClients, FieldMetadata fieldMetadata) {
        boolean byCode = fieldMetadata.getOperationalEnumMode() == EnumMode.ORDINAL;
        return fieldMetadata.getDynamicEnum().values().stream()
                .filter(variant -> (byCode ? String.valueOf(variant.code()) : variant.name()).equals(seenByClients))
                .findFirst();
    }

    private Object toStoredEnum(DynamicEnum.Variant variant, FieldMetadata fieldMetadata) {
        Optional<DynamicEnum.Storage> storage = enumStorage(fieldMetadata);
        if (storage.isPresent()) {
            return storage.get().toColumn(variant);
        }
        return switch (fieldMetadata.getStoredEnumMode()) {
            case STRING -> encodeEnumName(variant.name(), fieldMetadata.getColumnType());
            case ORDINAL -> encodeEnumCode((long) variant.code(), fieldMetadata.getColumnType());
        };
    }

    private Object encodeEnumName(String name, ColumnType columnType) {
        Object encoded = encode(columnType, new SpeedyText(name));
        return encoded != null ? encoded : name;
    }

    private Object encodeEnumCode(Long code, ColumnType columnType) {
        return switch (columnType) {
            case INTEGER, SMALLINT -> code;
            case BIGINT -> {
                Object encoded = encode(columnType, new SpeedyInt(code));
                yield encoded != null ? encoded : code;
            }
            default ->
                    throw new RuntimeException("Enum stored as ORDINAL cannot be written to column type: " + columnType);
        };
    }

    public SpeedyValue toSpeedyValue(Object instance, FieldMetadata fieldMetadata) throws SpeedyHttpException {
        if (instance == null) {
            return SpeedyNull.SPEEDY_NULL;
        }

        ColumnType columnType = fieldMetadata.getColumnType();
        ValueType valueType = fieldMetadata.getValueType();

        Optional<DynamicEnum.Storage> enumStorage = enumStorage(fieldMetadata);
        if (enumStorage.isPresent()) {
            DynamicEnum.Variant variant = enumStorage.get().fromColumn(instance);
            if (variant == null) return SpeedyNull.SPEEDY_NULL;
            return valueType == ValueType.ENUM_ORD
                    ? new SpeedyEnum((long) variant.code(), fieldMetadata)
                    : new SpeedyEnum(variant.name(), fieldMetadata);
        }

        return switch (valueType) {
            case BOOL -> new SpeedyBoolean((Boolean) instance);
            case TEXT -> {
                Codec<?> codec = dialect.findCodec(columnType, instance.getClass());
                if (codec != null) {
                    yield codec.safeDecode(instance);
                }
                yield new SpeedyText(String.valueOf(instance));
            }
            case ENUM -> {
                try {
                    if (fieldMetadata.getStoredEnumMode() == EnumMode.ORDINAL) {
                        int ord = instance instanceof Number n ? n.intValue()
                                : Integer.parseInt(String.valueOf(instance));
                        String name = fieldMetadata.getDynamicEnum()
                                .fromCode(ord)
                                .orElseThrow(() -> new RuntimeException(
                                        "DB contains unknown enum ordinal " + ord
                                                + " for field " + fieldMetadata.getOutputPropertyName()))
                                .name();
                        yield new SpeedyEnum(name, fieldMetadata);
                    }
                    yield new SpeedyEnum(String.valueOf(instance), fieldMetadata);
                } catch (SpeedyHttpException e) {
                    throw new RuntimeException(e);
                }
            }
            case ENUM_ORD -> {
                try {
                    if (fieldMetadata.getStoredEnumMode() == EnumMode.STRING) {
                        String name = String.valueOf(instance);
                        long code = fieldMetadata.getDynamicEnum()
                                .fromName(name)
                                .orElseThrow(() -> new RuntimeException(
                                        "DB contains unknown enum name '" + name
                                                + "' for field " + fieldMetadata.getOutputPropertyName()))
                                .code();
                        yield new SpeedyEnum(code, fieldMetadata);
                    }
                    if (instance instanceof Number n) {
                        yield new SpeedyEnum(n.longValue(), fieldMetadata);
                    }
                    yield new SpeedyEnum(Long.parseLong(String.valueOf(instance)), fieldMetadata);
                } catch (SpeedyHttpException e) {
                    throw new RuntimeException(e);
                }
            }
            case INT -> {
                Codec<?> codec = dialect.findCodec(columnType, instance.getClass());
                if (codec != null) {
                    yield codec.safeDecode(instance);
                }
                if (instance instanceof Number n) {
                    yield new SpeedyInt(n.longValue());
                }
                throw new RuntimeException("Unsupported INT java type: " + instance.getClass());
            }
            case FLOAT -> {
                Codec<?> codec = dialect.findCodec(columnType, instance.getClass());
                if (codec != null) {
                    yield codec.safeDecode(instance);
                }
                if (instance instanceof Number n) {
                    yield new SpeedyDouble(n.doubleValue());
                }
                throw new RuntimeException("Unsupported FLOAT java type: " + instance.getClass());
            }
            case DATE -> decodeOrThrow(columnType, instance);
            case TIME -> decodeOrThrow(columnType, instance);
            case DATE_TIME -> decodeOrThrow(columnType, instance);
            case ZONED_DATE_TIME -> decodeOrThrow(columnType, instance);
            case OBJECT, COLLECTION ->
                    throw new RuntimeException("Cannot convert container types from column value");
            case NULL -> SpeedyNull.SPEEDY_NULL;
        };
    }

    public Object toColumnType(SpeedyValue speedyValue, FieldMetadata fieldMetadata) {
        ColumnType columnType = fieldMetadata.getColumnType();

        if (fieldMetadata.isEnum() && !speedyValue.isNull()) {
            return encodeEnum(speedyValue, fieldMetadata);
        }

        return switch (speedyValue.getValueType()) {
            case BOOL -> switch (columnType) {
                case BOOLEAN -> speedyValue.asBoolean();
                default -> throw new RuntimeException("Unsupported column type: " + columnType);
            };
            case TEXT -> {
                Object encoded = encode(columnType, speedyValue);
                if (encoded != null) yield encoded;
                yield ((SpeedyText) speedyValue).asText();
            }
            case INT -> {
                SpeedyInt speedyInt = (SpeedyInt) speedyValue;
                Object encoded = encode(columnType, speedyInt);
                if (encoded != null) yield encoded;
                yield switch (columnType) {
                    case INTEGER, SMALLINT -> speedyInt.asInt();
                    case BIGINT -> speedyInt.asLong();
                    default -> throw new RuntimeException("Unsupported column type: " + columnType);
                };
            }
            case FLOAT -> {
                SpeedyDouble speedyDouble = (SpeedyDouble) speedyValue;
                Object encoded = encode(columnType, speedyDouble);
                if (encoded != null) yield encoded;
                yield switch (columnType) {
                    case FLOAT -> speedyDouble.asDouble().floatValue();
                    case DOUBLE -> speedyDouble.asDouble();
                    default -> throw new RuntimeException("Unsupported column type: " + columnType);
                };
            }
            case DATE -> encodeOrThrow(columnType, (SpeedyDate) speedyValue);
            case TIME -> encodeOrThrow(columnType, (SpeedyTime) speedyValue);
            case DATE_TIME -> encodeOrThrow(columnType, (SpeedyDateTime) speedyValue);
            case ZONED_DATE_TIME -> encodeOrThrow(columnType, (SpeedyZonedDateTime) speedyValue);
            case ENUM, ENUM_ORD, OBJECT, COLLECTION ->
                    throw new RuntimeException("Cannot convert from " + speedyValue + " to " + columnType);
            case NULL -> null;
        };
    }
}

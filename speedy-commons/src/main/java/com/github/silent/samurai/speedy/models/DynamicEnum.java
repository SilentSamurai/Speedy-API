package com.github.silent.samurai.speedy.models;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public class DynamicEnum {

    private final Variant[] variants;
    private final Map<String, Variant> byName;
    private final Map<Integer, Variant> byCode;
    private final Storage storage;

    public DynamicEnum(Variant[] variants) {
        this(variants, null);
    }

    private DynamicEnum(Variant[] variants, Storage storage) {
        this.variants = variants;
        this.storage = storage;
        this.byName = Arrays.stream(variants)
                .collect(Collectors.toUnmodifiableMap(Variant::name, v -> v));
        this.byCode = Arrays.stream(variants)
                .collect(Collectors.toUnmodifiableMap(Variant::code, v -> v));
    }

    public static DynamicEnum of(Class<? extends Enum<?>> enumClass) {
        Enum<?>[] enums = enumClass.getEnumConstants();
        Variant[] variants = new Variant[enums.length];
        for (int i = 0; i < enums.length; i++) {
            variants[i] = new Variant(enums[i].name(), enums[i].ordinal());
        }
        return new DynamicEnum(variants);
    }

    /// The same enum, kept in the database in a form of its own.
    public DynamicEnum storedAs(Storage storage) {
        return new DynamicEnum(variants, storage);
    }

    /// Present if columns hold neither the name nor the code of a variant.
    public Optional<Storage> storage() {
        return Optional.ofNullable(storage);
    }

    public Optional<Variant> fromName(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    public Optional<Variant> fromCode(long code) {
        return code == (int) code ? Optional.ofNullable(byCode.get((int) code)) : Optional.empty();
    }

    public List<Variant> values() {
        return List.of(variants);
    }

    public record Variant(String name, int code) {
    }

    /// Translates between an enum and what the application keeps in the column for it, for example
    /// {@code "h"} for {@code HIGH}.
    public interface Storage {

        Object toColumn(Variant variant);

        /// Null if the application reads this column value as no value.
        Variant fromColumn(Object columnValue);
    }
}

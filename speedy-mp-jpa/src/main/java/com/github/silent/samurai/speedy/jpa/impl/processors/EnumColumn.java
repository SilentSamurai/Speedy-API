package com.github.silent.samurai.speedy.jpa.impl.processors;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.EnumMode;
import com.github.silent.samurai.speedy.exceptions.NotFoundException;
import com.github.silent.samurai.speedy.jpa.impl.util.JavaType2ColumnType;
import com.github.silent.samurai.speedy.models.DynamicEnum;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;

/// What the column of an enum without {@code @Enumerated} holds.
///
/// The field alone does not tell. JPA stores such an enum as a number, but {@code @JdbcTypeCode}
/// changes that, and so does a converter, also one that applies itself to all fields of a type.
/// Hibernate has worked it out already, so it is asked.
///
/// @param type null if it follows from {@code mode}
record EnumColumn(EnumMode mode, ColumnType type, DynamicEnum values) {

    static <E extends Enum<E>> EnumColumn of(EntityManagerFactory entityManagerFactory, Class<?> entityClass,
                                             String attribute, Class<E> enumClass) {
        DynamicEnum values = DynamicEnum.of(enumClass);
        JdbcMapping mapping = findMapping(entityManagerFactory, entityClass, attribute);
        if (mapping == null) {
            return new EnumColumn(EnumMode.ORDINAL, null, values);
        }
        EnumMode mode = mapping.getJdbcType().isNumber() ? EnumMode.ORDINAL : EnumMode.STRING;
        if (mapping.getValueConverter() == null) {
            return new EnumColumn(mode, null, values);
        }
        Converted<E, ?> converted = new Converted<>(enumClass, converter(mapping));
        return new EnumColumn(mode, converted.columnType(), values.storedAs(converted));
    }

    private static JdbcMapping findMapping(EntityManagerFactory entityManagerFactory, Class<?> entityClass, String attribute) {
        SessionFactoryImplementor hibernate;
        try {
            hibernate = entityManagerFactory.unwrap(SessionFactoryImplementor.class);
        } catch (PersistenceException e) {
            return null; // Another JPA provider.
        }
        return hibernate.getMappingMetamodel().getEntityDescriptor(entityClass).findSubPart(attribute, null)
                instanceof BasicValuedMapping basic ? basic.getJdbcMapping() : null;
    }

    @SuppressWarnings("unchecked") // The attribute is of the enum type, so its converter is too.
    private static <E extends Enum<E>> BasicValueConverter<E, ?> converter(JdbcMapping mapping) {
        return (BasicValueConverter<E, ?>) mapping.getValueConverter();
    }

    /// Leaves both directions to the converter of the application, so that each side can read what
    /// the other one wrote.
    private record Converted<E extends Enum<E>, C>(Class<E> enumClass, BasicValueConverter<E, C> converter)
            implements DynamicEnum.Storage {

        @Override
        public Object toColumn(DynamicEnum.Variant variant) {
            return converter.toRelationalValue(Enum.valueOf(enumClass, variant.name()));
        }

        @Override
        public DynamicEnum.Variant fromColumn(Object columnValue) {
            // The driver may return another type than the converter takes, such as Integer for Short.
            E constant = converter.toDomainValue(converter.getRelationalJavaType().wrap(columnValue, null));
            return constant == null ? null : new DynamicEnum.Variant(constant.name(), constant.ordinal());
        }

        ColumnType columnType() {
            try {
                return JavaType2ColumnType.fromClass(converter.getRelationalJavaType().getJavaTypeClass());
            } catch (NotFoundException e) {
                return null;
            }
        }
    }
}

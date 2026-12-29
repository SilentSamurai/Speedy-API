package com.github.silent.samurai.speedy.jpa.impl.processors;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;

/// What Hibernate worked out about a field and the annotations on it do not tell.
final class HibernateMapping {

    private HibernateMapping() {
    }

    /// Null if the field is not a plain value.
    static JdbcMapping valueOf(EntityManagerFactory entityManagerFactory, Class<?> entityClass, String attribute) {
        return find(entityManagerFactory, entityClass, attribute) instanceof BasicValuedMapping basic
                ? basic.getJdbcMapping() : null;
    }

    /// The name that the naming strategy of the application gave to the column. Null if the field has none
    /// of its own or several.
    static String columnNameOf(EntityManagerFactory entityManagerFactory, Class<?> entityClass, String attribute) {
        ModelPart part = find(entityManagerFactory, entityClass, attribute);
        if (part instanceof ToOneAttributeMapping toOne) {
            if (toOne.getSideNature() != ForeignKeyDescriptor.Nature.KEY || toOne.getJdbcTypeCount() != 1) {
                return null;
            }
            return toOne.getForeignKeyDescriptor().getSelectable(0).getSelectionExpression();
        }
        return part instanceof SelectableMapping column && !column.isFormula() ? column.getSelectionExpression() : null;
    }

    /// As {@link #columnNameOf(EntityManagerFactory, Class, String)}, for a foreign key of several columns:
    /// the one that references {@code referencedColumn}. Null if there is none.
    static String columnNameOf(EntityManagerFactory entityManagerFactory, Class<?> entityClass, String attribute,
                               String referencedColumn) {
        if (find(entityManagerFactory, entityClass, attribute) instanceof ToOneAttributeMapping toOne
                && toOne.getSideNature() == ForeignKeyDescriptor.Nature.KEY) {
            ForeignKeyDescriptor foreignKey = toOne.getForeignKeyDescriptor();
            for (int i = 0; i < foreignKey.getJdbcTypeCount(); i++) {
                if (referencedColumn.equalsIgnoreCase(foreignKey.getTargetPart().getSelectable(i).getSelectionExpression())) {
                    return foreignKey.getKeyPart().getSelectable(i).getSelectionExpression();
                }
            }
        }
        return null;
    }

    private static ModelPart find(EntityManagerFactory entityManagerFactory, Class<?> entityClass, String attribute) {
        SessionFactoryImplementor hibernate;
        try {
            hibernate = entityManagerFactory.unwrap(SessionFactoryImplementor.class);
        } catch (PersistenceException e) {
            return null; // Another JPA provider.
        }
        return hibernate.getMappingMetamodel().getEntityDescriptor(entityClass).findSubPart(attribute, null);
    }
}

package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.metadata.AssociationColumn;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/// Rows in the form a policy decides about them.
///
/// A row knows only the key of a row it links to, but a rule may test any field of that linked row, as
/// in {@code category.name}. This loads the linked rows that the caller's rules test, for all rows of
/// a request at once, and puts them into copies. The original rows stay as they are, because they are
/// what gets written or returned.
///
/// Linked rows always come from the database, even if the row brings one along: in a create request
/// that is only what the caller claims about it. For the same reason they are loaded anew for each
/// step that decides about rows, since a write or an event handler may have changed them in between.
final class PolicyRows {

    private final Map<SpeedyEntity, SpeedyEntity> completed = new IdentityHashMap<>();

    private PolicyRows() {
    }

    static PolicyRows load(SpeedyContext context, PermissionType action, Collection<SpeedyEntity> rows)
            throws SpeedyHttpException {
        PolicyRows result = new PolicyRows();
        for (Map.Entry<FieldMetadata, List<SpeedyEntity>> link
                : rowsByLink(context.get(PolicyEngine.class), action, rows).entrySet()) {
            result.complete(link.getKey(), link.getValue(), context.get(QueryProcessor.class));
        }
        return result;
    }

    /// The row to hand to {@link PolicyEngine#isAuthorized} in place of {@code row}.
    SpeedyEntity of(SpeedyEntity row) {
        return completed.getOrDefault(row, row);
    }

    /// The associations a rule looks through, each with the rows that have it.
    private static Map<FieldMetadata, List<SpeedyEntity>> rowsByLink(PolicyEngine engine, PermissionType action,
                                                                     Collection<SpeedyEntity> rows) {
        Map<EntityMetadata, Set<FieldMetadata>> links = new HashMap<>();
        Map<FieldMetadata, List<SpeedyEntity>> rowsByLink = new LinkedHashMap<>();
        for (SpeedyEntity row : rows) {
            for (FieldMetadata link : links.computeIfAbsent(row.getMetadata(), entity -> links(engine, action, entity))) {
                rowsByLink.computeIfAbsent(link, key -> new ArrayList<>()).add(row);
            }
        }
        return rowsByLink;
    }

    private static Set<FieldMetadata> links(PolicyEngine engine, PermissionType action, EntityMetadata entity) {
        Set<FieldMetadata> links = new LinkedHashSet<>();
        for (QueryField field : engine.rowConditionFields(entity, action)) {
            if (field.isAssociated()) {
                links.add(field.getFieldMetadata());
            }
        }
        return links;
    }

    private void complete(FieldMetadata link, List<SpeedyEntity> rows, QueryProcessor queryProcessor)
            throws SpeedyHttpException {
        Map<SpeedyEntity, SpeedyValue> foreignKeys = new IdentityHashMap<>();
        for (SpeedyEntity row : rows) {
            foreignKeyOf(row, link).ifPresent(foreignKey -> foreignKeys.put(row, foreignKey));
        }
        Map<SpeedyValue, SpeedyEntity> linkedRows = foreignKeys.isEmpty()
                ? Map.of()
                : queryProcessor.fetchLinked(link, new LinkedHashSet<>(foreignKeys.values()));

        for (SpeedyEntity row : rows) {
            SpeedyValue foreignKey = foreignKeys.get(row);
            if (foreignKey == null && !row.has(link)) {
                continue; // not submitted, like any other field a create request leaves out
            }
            SpeedyEntity linkedRow = foreignKey == null ? null : linkedRows.get(foreignKey);
            completed.computeIfAbsent(row, PolicyRows::copyOf)
                    .put(link, linkedRow == null ? SpeedyNull.SPEEDY_NULL : linkedRow);
        }
    }

    private static Optional<SpeedyValue> foreignKeyOf(SpeedyEntity row, FieldMetadata link) {
        if (!row.has(link)) {
            return foreignKeyInOwnFields(row, link);
        }
        SpeedyValue value = row.get(link);
        return value != null && value.isObject()
                ? SpeedyEntityUtil.foreignKeyOf(value.asObject(), link)
                : Optional.empty();
    }

    /// The columns of a foreign key may belong to other fields, typically those of a composite primary
    /// key, with the association as a read-only view of them. A create request then has these fields
    /// instead of the association.
    private static Optional<SpeedyValue> foreignKeyInOwnFields(SpeedyEntity row, FieldMetadata link) {
        SpeedyEntity target = new SpeedyEntity(link.getAssociationMetadata());
        for (AssociationColumn column : link.getAssociationColumns()) {
            for (FieldMetadata field : row.getMetadata().getAllFields()) {
                if (!field.isAssociation() && row.has(field)
                        && column.localDbColumnName().equalsIgnoreCase(field.getDbColumnName())) {
                    target.put(column.targetKeyField(), row.get(field));
                }
            }
        }
        return SpeedyEntityUtil.foreignKeyOf(target, link);
    }

    private static SpeedyEntity copyOf(SpeedyEntity row) {
        SpeedyEntity copy = new SpeedyEntity(row.getMetadata());
        for (FieldMetadata field : row.getMetadata().getAllFields()) {
            if (row.has(field)) {
                copy.put(field, row.get(field));
            }
        }
        return copy;
    }
}

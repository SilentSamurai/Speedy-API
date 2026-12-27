package com.github.silent.samurai.speedy.backend;

import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.backend.RowWriter;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyNull;
import com.github.silent.samurai.speedy.models.SpeedyText;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;

import java.util.Optional;
import java.util.UUID;

/// Format-agnostic walker that flattens a source {@link SpeedyEntity} into a *column*
/// set of fields — the fields whose backing columns a
/// {@link RowWriter} should write.
/// Mutates the entity **in place**: removes key fields (for updates), flattens associations
/// to FK scalars, strips null/empty values, and injects generated UUIDs.
/// The write-side mirror of {@link RecordToSpeedy} and the persistence analogue of
/// {@code com.github.silent.samurai.speedy.serialization.SpeedyToStructure}.
///
/// Owns only the genuinely reusable, backend-neutral logic: application-side key generation,
/// skipping empty/null values, and flattening an association to the {@link SpeedyValue} of its
/// foreign-key target. It deliberately does **not** convert values to column types — that leaf
/// codec lives in the backend port (the {@code RowWriter}), so the entity stays in
/// {@link SpeedyValue} currency.
public class SpeedyToRecord {

    /// Flattens the entity for INSERT in place. Generated keys (UUID) are produced here and written
    /// directly onto {@code entity} so the caller can refetch by primary key afterwards.
    /// Returns the same instance.
    public SpeedyEntity toInsertColumns(SpeedyEntity entity) throws SpeedyHttpException {
        EntityMetadata entityMetadata = entity.getMetadata();

        for (FieldMetadata fieldMetadata : entityMetadata.getAllFields()) {
            if (fieldMetadata instanceof KeyFieldMetadata && ((KeyFieldMetadata) fieldMetadata).shouldGenerateKey()) {
                entity.put(fieldMetadata, new SpeedyText(UUID.randomUUID().toString()));
            } else {
                if (!entity.has(fieldMetadata) || entity.get(fieldMetadata).isEmpty() || entity.get(fieldMetadata).isNull()) {
                    if (entity.has(fieldMetadata)) {
                        entity.remove(fieldMetadata);
                    }
                    continue;
                }
                flattenAssociation(entity, fieldMetadata);
            }
        }
        return entity;
    }

    /// Flattens the entity for UPDATE in place over all non-key fields. Removes key fields from
    /// the entity and flattens association non-key fields to FK scalars. Returns the same instance.
    public SpeedyEntity toUpdateColumns(SpeedyEntity entity) throws SpeedyHttpException {
        EntityMetadata entityMetadata = entity.getMetadata();

        for (KeyFieldMetadata keyField : entityMetadata.getKeyFields()) {
            if (entity.has(keyField)) {
                entity.remove(keyField);
            }
        }

        for (FieldMetadata fieldMetadata : entityMetadata.getAllNonKeyFields()) {
            if (entity.has(fieldMetadata)
                    && !entity.get(fieldMetadata).isEmpty()
                    && !entity.get(fieldMetadata).isNull()) {
                flattenAssociation(entity, fieldMetadata);
            } else if (entity.has(fieldMetadata)) {
                entity.remove(fieldMetadata);
            }
        }
        return entity;
    }

    /// Flattens the entity for a full-replace (PUT) in place over all non-key fields. Like
    /// {@link #toUpdateColumns} it removes key fields and flattens association FK scalars, but a
    /// non-key field that the client *omitted* is not dropped: if it is a resettable column
    /// (updatable, nullable, and not auto-generated) it is set to {@link SpeedyNull} so the write
    /// nulls the column. Required / read-only / auto-generated fields are left to the database
    /// (required fields are enforced present by validation before this runs). Returns the same
    /// instance.
    public SpeedyEntity toReplaceColumns(SpeedyEntity entity) throws SpeedyHttpException {
        EntityMetadata entityMetadata = entity.getMetadata();

        for (KeyFieldMetadata keyField : entityMetadata.getKeyFields()) {
            if (entity.has(keyField)) {
                entity.remove(keyField);
            }
        }

        for (FieldMetadata fieldMetadata : entityMetadata.getAllNonKeyFields()) {
            boolean supplied = entity.has(fieldMetadata)
                    && !entity.get(fieldMetadata).isEmpty()
                    && !entity.get(fieldMetadata).isNull();
            if (supplied) {
                flattenAssociation(entity, fieldMetadata);
            } else if (isClearedWhenOmitted(fieldMetadata)) {
                // Omitted (or explicitly null) nullable column -> reset to NULL for full replace.
                entity.put(fieldMetadata, SpeedyNull.SPEEDY_NULL);
            } else if (entity.has(fieldMetadata)) {
                // Not resettable (required / read-only / auto-generated): leave it to the DB.
                entity.remove(fieldMetadata);
            }
        }
        return entity;
    }

    /// Whether a full replace (PUT) resets this non-key field to NULL when the request leaves it
    /// out. Authorization asks the same question, because clearing a field is writing to it.
    public static boolean isClearedWhenOmitted(FieldMetadata fieldMetadata) {
        return fieldMetadata.isUpdatable()
                && fieldMetadata.isNullable()
                && !fieldMetadata.isAutoGenerated();
    }

    /// Replaces the nested target object with the foreign key itself: the bare scalar for a
    /// single-column foreign key, the target's whole key when the association spans several columns.
    /// A target that doesn't carry a usable value for every column identifies no row, so the field is
    /// dropped from the write rather than written half-set.
    private void flattenAssociation(SpeedyEntity entity, FieldMetadata fieldMetadata) throws SpeedyHttpException {
        if (!fieldMetadata.isAssociation()) {
            return;
        }
        SpeedyEntity associatedEntity = entity.get(fieldMetadata).asObject();
        Optional<SpeedyValue> foreignKey = SpeedyEntityUtil.foreignKeyOf(associatedEntity, fieldMetadata);
        if (foreignKey.isEmpty()) {
            entity.remove(fieldMetadata);
            return;
        }
        entity.put(fieldMetadata, foreignKey.get());
    }
}

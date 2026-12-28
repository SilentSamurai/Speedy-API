package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.backend.SpeedyToRecord;
import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.ForbiddenException;
import com.github.silent.samurai.speedy.exceptions.InternalServerError;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyUpdateBody;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;

/// PATCH/PUT authorization gate. It runs in the update chain after ETag stamping and before the
/// terminal write handler, so every item is checked before any row lifecycle event or SQL write
/// starts, regardless of transaction mode.
public class UpdateAuthorizationPreflight implements Handler {

    private final PermissionType permission;

    public UpdateAuthorizationPreflight(PermissionType permission) {
        this.permission = permission;
    }

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        SpeedyUpdateBody body = (SpeedyUpdateBody) context.get(SpeedyBody.class);
        if (body.getItems().isEmpty()) {
            return;
        }

        EntityMetadata entityMetadata = context.get(SpeedyUriContext.class).getParsedQuery().getFrom();
        DbCheckEntities existingEntities = context.get(DbCheckEntities.class);
        PolicyEngine engine = context.find(PolicyEngine.class)
                .orElseThrow(() -> new InternalServerError("Policy engine is required"));

        PolicyRows rows = PolicyRows.load(context, permission, existingEntities.byKey().values());

        for (SpeedyUpdateBody.Item item : body.getItems()) {
            SpeedyEntity existingRow = rows.of(existingEntities.get(item.getPk()));
            if (!enforceFieldPolicy(engine, entityMetadata, item.getEntity(), existingRow)) {
                enforceRowPolicy(engine, entityMetadata, existingRow);
            }
            if (permission == PermissionType.REPLACE) {
                enforceClearedFieldPolicy(engine, entityMetadata, item.getEntity(), existingRow);
            }
        }
    }

    /// Checks every supplied writable field against the row's persisted state. Returns whether the
    /// item supplied any, i.e. whether this check has decided anything about the row.
    private boolean enforceFieldPolicy(PolicyEngine engine, EntityMetadata entityMetadata,
                                       SpeedyEntity requestEntity, SpeedyEntity existingRow)
            throws SpeedyHttpException {
        boolean anySupplied = false;
        for (FieldMetadata field : entityMetadata.getAllFields()) {
            if (field instanceof KeyFieldMetadata || !requestEntity.has(field)) {
                continue;
            }
            anySupplied = true;
            if (engine.isAuthorized(permission, PolicyTarget.field(entityMetadata, field), existingRow)
                    != PolicyEffect.ALLOW) {
                throw new ForbiddenException("Field '" + field.getOutputPropertyName() + "' not permitted on "
                        + permission.name().toLowerCase());
            }
        }
        return anySupplied;
    }

    /// Checks the fields a PUT leaves out and thereby resets to NULL. Refused whether or not the row
    /// currently holds a value, so that the outcome cannot be used to find out if it does. The
    /// {@code @SpeedyETag} field is exempt: Speedy stamps it on every write, so it is never cleared.
    private void enforceClearedFieldPolicy(PolicyEngine engine, EntityMetadata entityMetadata,
                                           SpeedyEntity requestEntity, SpeedyEntity existingRow)
            throws ForbiddenException {
        FieldMetadata versionField = entityMetadata.getVersionField().orElse(null);
        for (FieldMetadata field : entityMetadata.getAllNonKeyFields()) {
            if (requestEntity.has(field) || field.equals(versionField) || !SpeedyToRecord.isClearedWhenOmitted(field)) {
                continue;
            }
            if (engine.isAuthorized(permission, PolicyTarget.field(entityMetadata, field), existingRow)
                    != PolicyEffect.ALLOW) {
                throw new ForbiddenException("Field '" + field.getOutputPropertyName() + "' not permitted on "
                        + permission.name().toLowerCase() + " (omitting it would clear it)");
            }
        }
    }

    /// Covers an item that names a row but no writable field. It is still a write — it fires the
    /// update events and refreshes a {@code @SpeedyETag} — so the row must be one the caller may
    /// change in at least one field. Asked per field rather than of the entity as a whole, because
    /// a DENY on one field must not make the rest of the row off limits.
    private void enforceRowPolicy(PolicyEngine engine, EntityMetadata entityMetadata, SpeedyEntity existingRow)
            throws ForbiddenException {
        boolean updatable = entityMetadata.getAllNonKeyFields().stream()
                .anyMatch(field -> engine.isAuthorized(permission, PolicyTarget.field(entityMetadata, field), existingRow)
                        == PolicyEffect.ALLOW);
        if (!updatable) {
            throw new ForbiddenException(
                    permission.name().toLowerCase() + " not allowed for " + entityMetadata.getName());
        }
    }
}

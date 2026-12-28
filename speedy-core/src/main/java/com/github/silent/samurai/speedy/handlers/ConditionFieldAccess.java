package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.ForbiddenException;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;

/// Guards the fields that the rules of a write read from stored rows. Whether the write succeeds tells
/// the caller what such a field holds, so they have to be able to read it anyway.
final class ConditionFieldAccess {

    private ConditionFieldAccess() {
    }

    /// Refuses the write unless the caller may read {@code field} on every row of the entity it belongs
    /// to. A primary key is exempt: the caller names the row by it, or sees it in the association.
    static void requireReadable(PolicyEngine engine, FieldMetadata field, PermissionType write)
            throws ForbiddenException {
        if (field instanceof KeyFieldMetadata) {
            return;
        }
        PolicyTarget target = PolicyTarget.field(field.getEntityMetadata(), field);
        if (engine.isAuthorized(PermissionType.READ, target, null) != PolicyEffect.ALLOW) {
            throw new ForbiddenException("Field '" + field.getOutputPropertyName()
                    + "' is used in a policy " + write.name().toLowerCase()
                    + " condition but is not readable");
        }
    }
}

package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.InternalServerError;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.response.SpeedyResponse;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.SpeedyEntityResponse;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BiPredicate;

public class ReadFieldFilterHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        SpeedyResponse response = context.get(SpeedyResponse.class);
        if (!(response instanceof SpeedyEntityResponse entityResponse)) {
            return;
        }
        PolicyEngine engine = context.find(PolicyEngine.class)
                .orElseThrow(() -> new InternalServerError("Policy engine is required"));
        // Before anything is written: the predicate runs while the response is being sent.
        PolicyRows rows = PolicyRows.load(context, PermissionType.READ, writtenRows(entityResponse.getPayload()));

        BiPredicate<SpeedyEntity, FieldMetadata> existing = entityResponse.getFieldPredicate();
        BiPredicate<SpeedyEntity, FieldMetadata> policyVisible = (row, field) ->
                field instanceof KeyFieldMetadata
                        || engine.isAuthorized(PermissionType.READ, PolicyTarget.field(row.getMetadata(), field), rows.of(row))
                                == PolicyEffect.ALLOW;

        context.put(SpeedyResponse.class, entityResponse.toBuilder()
                .fieldPredicate(existing.and(policyVisible))
                .build());
    }

    /// The rows of a response, with the ones expanded into them. An association that is not expanded is
    /// written as its key only, which no rule decides about.
    private static Set<SpeedyEntity> writtenRows(Collection<? extends SpeedyValue> payload) {
        Set<SpeedyEntity> rows = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(payload, rows);
        return rows;
    }

    private static void collect(Collection<? extends SpeedyValue> values, Set<SpeedyEntity> rows) {
        for (SpeedyValue value : values) {
            if (value == null || !value.isObject() || value instanceof SpeedyEntityKey) {
                continue;
            }
            SpeedyEntity row = value.asObject();
            if (!rows.add(row)) {
                continue;
            }
            for (FieldMetadata association : row.getMetadata().getAssociatedFields()) {
                if (row.has(association)) {
                    SpeedyValue linked = row.get(association);
                    collect(linked != null && linked.isCollection()
                            ? linked.asCollection() : Collections.singletonList(linked), rows);
                }
            }
        }
    }
}

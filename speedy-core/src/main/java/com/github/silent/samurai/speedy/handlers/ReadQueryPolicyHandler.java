package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.InternalServerError;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.OrderBy;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.models.SpeedyQueryImpl;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.condition.ConditionFields;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.utils.ReadQueryResolver;

import java.util.List;

/// Applies every policy decision that can be made before a GET or $query is executed.
///
/// Both operations resolve to the same {@link SpeedyQuery} shape, so this handler performs their
/// shared entity gate, filter/sort field checks, row-visibility injection, and policy-variable
/// resolution without branching on the request type. Row-backed response field filtering remains
/// the responsibility of {@link ReadFieldFilterHandler} after the query has executed.
public class ReadQueryPolicyHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        PolicyEngine engine = context.find(PolicyEngine.class)
                .orElseThrow(() -> new InternalServerError("Policy engine is required"));
        SpeedyQuery query = ReadQueryResolver.resolve(context);
        EntityMetadata entityMetadata = query.getFrom();

        ReadPolicy.requireReadable(engine, entityMetadata);
        enforceReferencedFieldAccess(engine, query);
        loadConditionFields(engine, entityMetadata, query);
        applyRowRules(engine, query);
    }

    private void enforceReferencedFieldAccess(PolicyEngine engine, SpeedyQuery query)
            throws BadRequestException {
        List<QueryField> referenced = ConditionFields.pathsIn(query.getWhere());
        for (OrderBy orderBy : query.getOrderByList()) {
            referenced.add(orderBy.getField());
        }

        for (QueryField path : referenced) {
            requireUsable(engine, path.getMetadataForParsing());
            if (path.isAssociated()) {
                // category.name also tells which category the row has.
                requireUsable(engine, path.getFieldMetadata());
            }
        }
    }

    private void requireUsable(PolicyEngine engine, FieldMetadata field) throws BadRequestException {
        PolicyEffect effect = field instanceof KeyFieldMetadata key
                ? engine.isKeyUsableInQuery(key)
                : engine.isAuthorized(PermissionType.READ, PolicyTarget.field(field.getEntityMetadata(), field), null);
        if (effect != PolicyEffect.ALLOW) {
            throw new BadRequestException(
                    "Field '" + field.getOutputPropertyName() + "' cannot be used in a filter or sort");
        }
    }

    /// {@code $select} also limits what is loaded. A field a rule tests must not be missing then: it
    /// would read as empty, and {@link ReadFieldFilterHandler} would decide on that.
    private void loadConditionFields(PolicyEngine engine, EntityMetadata entityMetadata, SpeedyQuery query) {
        if (query.getSelect().isEmpty()) {
            return;
        }
        List<String> fields = engine.rowConditionFields(entityMetadata, PermissionType.READ).stream()
                .map(field -> field.getFieldMetadata().getOutputPropertyName())
                .toList();
        if (!fields.isEmpty()) {
            ((SpeedyQueryImpl) query).loadAlso(fields);
        }
    }

    private void applyRowRules(PolicyEngine engine, SpeedyQuery query) throws SpeedyHttpException {
        BooleanCondition where = ReadPolicy.onlyVisibleRows(engine, query.getFrom(), query.getWhere());
        if (where != query.getWhere()) {
            ((SpeedyQueryImpl) query).setWhere(where);
        }
    }
}

package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.InternalServerError;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.models.aggregate.Aggregate;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.GroupField;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.condition.ConditionFields;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;

import java.util.ArrayList;
import java.util.List;

/// The read policy for {@code $aggregate}. The result has no rows that fields could be removed from, so
/// everything is decided before the query runs:
/// - The rows are those the caller may see, as in {@code $query}.
/// - The caller must be able to read every field the request uses on each of those rows, also in
///   {@code $where}. {@code $having} and {@code $orderBy} only name what is checked already.
/// - No row rules are applied to linked entities, so of those a field must be readable on every row.
public class AggregatePolicyHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        PolicyEngine engine = context.find(PolicyEngine.class)
                .orElseThrow(() -> new InternalServerError("Policy engine is required"));
        AggregateQuery query = (AggregateQuery) context.get(SpeedyBody.class);

        ReadPolicy.requireReadable(engine, query.from());
        for (QueryField field : usedFields(query)) {
            requireUsable(engine, field);
        }
        context.put(SpeedyBody.class, query.withWhere(ReadPolicy.onlyVisibleRows(engine, query.from(), query.where())));
    }

    private static List<QueryField> usedFields(AggregateQuery query) {
        List<QueryField> fields = new ArrayList<>(ConditionFields.pathsIn(query.where()));
        for (GroupField group : query.groupBy()) {
            fields.add(group.field());
        }
        for (Aggregate aggregate : query.aggregates()) {
            if (aggregate.field() != null) {
                fields.add(aggregate.field());
            }
        }
        return fields;
    }

    private static void requireUsable(PolicyEngine engine, QueryField path) throws BadRequestException {
        FieldMetadata own = path.getFieldMetadata();
        if (engine.isReadableOnVisibleRows(own) != PolicyEffect.ALLOW) {
            throw refused(own);
        }
        if (path.isAssociated()) {
            FieldMetadata linked = path.getAssociatedFieldMetadata();
            if (!linked.getEntityMetadata().isReadAllowed() || onEveryRow(engine, linked) != PolicyEffect.ALLOW) {
                throw refused(linked);
            }
        }
    }

    private static PolicyEffect onEveryRow(PolicyEngine engine, FieldMetadata field) {
        return field instanceof KeyFieldMetadata key
                ? engine.isKeyUsableInQuery(key)
                : engine.isAuthorized(PermissionType.READ, PolicyTarget.field(field.getEntityMetadata(), field), null);
    }

    private static BadRequestException refused(FieldMetadata field) {
        return new BadRequestException("Field '" + field.getOutputPropertyName() + "' cannot be used in $aggregate");
    }
}

package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.exceptions.ForbiddenException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.policy.PolicyEngine;
import com.github.silent.samurai.speedy.policy.PolicyTarget;
import com.github.silent.samurai.speedy.policy.condition.ConditionResolver;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;

import java.util.List;
import java.util.Map;

/// What the read policy asks of every query, whether it returns rows or groups.
final class ReadPolicy {

    private ReadPolicy() {
    }

    /// Refuses a caller who has no access at all to the entity.
    static void requireReadable(PolicyEngine engine, EntityMetadata entity) throws ForbiddenException {
        if (engine.isAuthorized(PermissionType.READ, PolicyTarget.entity(entity)) == PolicyEffect.DENY) {
            throw new ForbiddenException("read not allowed for " + entity.getName());
        }
    }

    /// The filter to run instead of {@code where}: it also has the row rules, and the values of variables
    /// in place of their names.
    ///
    /// Every row has to meet the caller's filter and the row rules. A filter that starts with {@code $or}
    /// is a group of alternatives, so the rules must not go into it: a row would then only have to meet
    /// one of them.
    static BooleanCondition onlyVisibleRows(PolicyEngine engine, EntityMetadata entity, BooleanCondition where)
            throws SpeedyHttpException {
        return resolveVariables(engine, addRowRules(engine, entity, where));
    }

    private static BooleanCondition addRowRules(PolicyEngine engine, EntityMetadata entity, BooleanCondition where) {
        List<Condition> rowRules = engine.rowVisibilityConditions(entity);
        if (rowRules.isEmpty()) {
            return where;
        }
        BooleanCondition all = where;
        if (where == null || where.getOperator() != ConditionOperator.AND) {
            all = new BooleanConditionImpl(ConditionOperator.AND);
            if (where != null) {
                all.addSubCondition(where);
            }
        }
        rowRules.forEach(all::addSubCondition);
        return all;
    }

    private static BooleanCondition resolveVariables(PolicyEngine engine, BooleanCondition where)
            throws SpeedyHttpException {
        Map<String, SpeedyValue> variables = engine.getVariables();
        if (variables.isEmpty() || where == null || where.getConditions().isEmpty()) {
            return where;
        }
        return (BooleanCondition) ConditionResolver.resolve(where, variables);
    }
}

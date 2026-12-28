package com.github.silent.samurai.speedy.policy.condition;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Literal;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.models.SpeedyBoolean;
import com.github.silent.samurai.speedy.models.conditions.BinaryConditionImpl;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.models.conditions.NormalField;
import com.github.silent.samurai.speedy.serialization.MapStructureReader;
import com.github.silent.samurai.speedy.serialization.StructureToQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/// A row-level ABAC condition: a raw {@code Map} spec parsed lazily, on first use against the
/// entity it's evaluated for, by {@link StructureToQuery} — the same {@code $or}/{@code $and}/
/// operator/{@code ${variable}} grammar real request filters use, driven over the spec via
/// {@link MapStructureReader} instead of a bespoke second parser. Checked per-row for
/// isAuthorized decisions, and translated to a query {@link Condition} for WHERE-injection so
/// unreadable rows never come back from the database ({@link #toQueryCondition}). This is the
/// only kind of policy condition Speedy supports — there is no discriminator or plugin point.
public class QueryCondition {

    private static final Logger LOGGER = LoggerFactory.getLogger(QueryCondition.class);

    private final Map<String, Object> rawSpec;
    private Parsed parsed;

    public QueryCondition(Map<String, Object> rawSpec) {
        this.rawSpec = Map.copyOf(rawSpec);
    }

    /// What the condition says about the row in {@code ctx}; {@link ConditionResult#UNDECIDED} also if it
    /// does not fit the entity at all.
    public ConditionResult evaluate(ConditionContext ctx) {
        try {
            return ConditionEvaluator.evaluate(ensureParsed(ctx.entityMetadata()), ctx);
        } catch (SpeedyHttpException e) {
            return ConditionResult.UNDECIDED; // logged by ensureParsed
        }
    }

    /// The condition for a query that is to find the rows of an Allow. A part that cannot be decided is
    /// met by no row there, just as it grants nothing in {@link #evaluate}.
    public Condition toQueryCondition(ConditionContext ctx) {
        Condition noRow = noRow(ctx.entityMetadata());
        try {
            Condition condition = ConditionResolver.resolve(
                    ensureParsed(ctx.entityMetadata()), ctx.variables(), noRow);
            if (condition instanceof BooleanCondition bc
                    && bc.getOperator() == ConditionOperator.AND
                    && bc.getConditions().size() == 1) {
                condition = bc.getConditions().get(0);
            }
            return condition;
        } catch (SpeedyHttpException e) {
            return noRow; // logged by ensureParsed
        }
    }

    /// A condition no row meets, made of operators every backend has: no field is both null and not null.
    private static Condition noRow(EntityMetadata entityMetadata) {
        FieldMetadata field = Stream.concat(entityMetadata.getKeyFields().stream(), entityMetadata.getAllFields().stream())
                .filter(candidate -> !candidate.isCollection())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Entity '" + entityMetadata.getName() + "' has no fields"));
        BooleanCondition contradiction = new BooleanConditionImpl(ConditionOperator.AND);
        try {
            for (ConditionOperator operator : List.of(ConditionOperator.ISNULL, ConditionOperator.ISNOTNULL)) {
                contradiction.addSubCondition(
                        new BinaryConditionImpl(new NormalField(field), operator, new Literal(new SpeedyBoolean(true))));
            }
        } catch (SpeedyHttpException e) {
            throw new IllegalStateException(e);
        }
        return contradiction;
    }

    /// The entity fields this condition reads — both sides of every leaf predicate, so a
    /// {@code $field} operand counts while literals and {@code ${variable}} references do not. Used
    /// to enforce that a field cannot silently gate a write the caller can't otherwise read (see
    /// {@code PolicyEngine#writeConditionFields}).
    public List<QueryField> referencedFields(EntityMetadata entityMetadata) throws SpeedyHttpException {
        return ConditionFields.pathsIn(ensureParsed(entityMetadata));
    }

    private Condition ensureParsed(EntityMetadata entityMetadata) throws SpeedyHttpException {
        Parsed current = parsed;
        if (current == null || current.entity() != entityMetadata) {
            current = parse(entityMetadata);
            parsed = current;
        }
        if (current.failure() != null) {
            throw current.failure();
        }
        return current.condition();
    }

    private Parsed parse(EntityMetadata entityMetadata) {
        try {
            return new Parsed(entityMetadata, new StructureToQuery()
                    .parseCondition(entityMetadata, new MapStructureReader(rawSpec)), null);
        } catch (SpeedyHttpException e) {
            LOGGER.warn("A policy condition does not fit entity '{}': an Allow with it grants nothing, a Deny with it "
                    + "applies to every row", entityMetadata.getName(), e);
            return new Parsed(entityMetadata, null, e);
        }
    }

    /// The outcome of parsing for one entity, kept because a condition is evaluated for every field of
    /// every row.
    private record Parsed(EntityMetadata entity, Condition condition, SpeedyHttpException failure) {
    }
}

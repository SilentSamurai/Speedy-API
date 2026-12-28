package com.github.silent.samurai.speedy.policy;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.PermissionType;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.policy.condition.ConditionContext;
import com.github.silent.samurai.speedy.policy.condition.ConditionResult;
import com.github.silent.samurai.speedy.policy.condition.QueryCondition;
import com.github.silent.samurai.speedy.policy.model.PolicyDocument;
import com.github.silent.samurai.speedy.policy.model.PolicyEffect;
import com.github.silent.samurai.speedy.policy.model.SpeedyPolicy;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import lombok.Getter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The per-request decision core, built once from the {@link SpeedyAuthContext} a request resolved
/// (see {@code ISpeedyConfiguration.authContextPerReq()}). {@code DefaultSpeedyEngine} always
/// installs an engine; when the configuration supplies no context, it uses an empty
/// deny-by-default document.
///
/// Two ideas, not several:
/// - {@link #isAuthorized}: "is this (action, target, row) tuple allowed?" — two overloads. With a
///   row, this is the authoritative per-row/per-field decision (READ omission, CREATE/UPDATE field
///   rejection, DELETE). Without one, it answers what can be told before a row exists: for a
///   field-level READ that's "is this field readable on every row" (a conditional Allow does not
///   grant, and a conditional whole-entity Deny does deny, since there's no row to check either
///   condition against — used to keep such fields out of filters/sorts); for an entity-level target
///   that's the coarse pre-flight gate "does this caller have zero access to this entity
///   whatsoever," deliberately asymmetric — an unconditional
///   whole-entity DENY blocks immediately, but a field-specific DENY does not, since other fields
///   may still be readable, while any ALLOW rule at all (even field-specific or conditional) is
///   enough to avoid the block and defer to the row-bearing overload once a row exists.
///   Field-level READ visibility is always unconditional: a rule whose only matching selector is
///   field-specific (e.g. {@code "Entity.field"}) never gates on row data, even with a row in
///   hand. Only a whole-entity rule (e.g. {@code "Entity.*"}) may condition on row data for READ —
///   its condition is what decides which rows are visible at all (see
///   {@link #rowVisibilityConditions}); every visible row's fields are then governed only by
///   unconditional grants/denies. CREATE/UPDATE/REPLACE field-level checks are unaffected by this
///   restriction, since they validate a write rather than gate read visibility.
/// - {@link #rowVisibilityConditions}: not a per-target decision at all — it compiles a query
///   predicate for WHERE-injection so rows the caller can't read never come back from the
///   database. An empty list means "don't restrict", which is only the case if a rule grants every
///   row or no rule decides about rows; per-row field omission applies in any case. Only whole-entity
///   selectors are considered here, so a field-specific rule's condition can never affect which
///   rows come back — row visibility and field visibility are fully independent.
///
/// A condition that cannot be decided, because it does not fit the entity or uses a variable that is not
/// set, fails closed in both: it never makes an Allow apply, and always makes a Deny apply. See
/// {@link ConditionResult}.
public class PolicyEngine {

    private static final Logger LOGGER = LoggerFactory.getLogger(PolicyEngine.class);

    private final PolicyDocument document;
    @Getter
    private final Map<String, SpeedyValue> variables;
    /// Denies already logged as undecided; one line per request says enough.
    private final Set<SpeedyPolicy> reportedAsUndecided = new HashSet<>();

    public PolicyEngine(SpeedyAuthContext policy) {
        this.document = policy.document();
        this.variables = policy.variables() == null ? Map.of() : Map.copyOf(policy.variables());
    }

    /// Whether {@code action} is permitted on {@code target} given {@code row}'s current state.
    /// {@code target.field() == null} asks an entity-level question (CREATE/DELETE, or the
    /// READ/UPDATE entity gate's explicit-deny check); a non-null field asks a field-level question
    /// (READ omission, CREATE/UPDATE field rejection). With {@code row == null} no condition can be
    /// evaluated, so a conditional rule is skipped, with one exception that keeps query-time
    /// filter/sort checks closed: for a READ of a field, a conditional whole-entity Deny counts as
    /// a Deny. It hides the field on some rows, and filtering or sorting on it would leak what those
    /// rows hold. A conditional Allow is skipped for the same reason: it does not grant the field on
    /// every row. An explicit DENY always beats an ALLOW; absent both, the document's default effect
    /// governs. For a READ field-level question, a rule whose only matching selector is
    /// field-specific never applies if it carries conditions — field visibility is unconditional;
    /// only a whole-entity rule's condition may gate on row data.
    ///
    /// A condition may read a linked row, as in {@code category.name}. {@code row} must then hold that
    /// linked row, not only its key; see {@link #rowConditionFields}.
    public PolicyEffect isAuthorized(PermissionType action, PolicyTarget target, SpeedyEntity row) {
        boolean readsField = action == PermissionType.READ && target.field() != null;
        return decide(action, target, row, readsField ? Set.of(PolicyEffect.DENY) : Set.of());
    }

    /// Whether a query may filter or sort by a primary key field, of the entity it reads or of one
    /// that entity points to. The response shows the key even of a row whose other fields a
    /// conditional whole-entity Deny hides, so unlike for other fields such a rule does not stand in
    /// the way. The key still has to be granted, and not denied outright, like any other field.
    public PolicyEffect isKeyUsableInQuery(KeyFieldMetadata key) {
        return decide(PermissionType.READ, PolicyTarget.field(key.getEntityMetadata(), key), null, Set.of());
    }

    /// Whether the caller may read {@code field} on every row that {@link #rowVisibilityConditions} lets
    /// through. Only for a query that applies those conditions to the entity the field belongs to.
    ///
    /// Such a query sees no row but those that some Allow on whole rows grants, and that Allow grants all
    /// their fields. So unlike in {@link #isAuthorized} without a row, a conditional one counts. A
    /// conditional Deny on whole rows leaves its rows in, so it still denies every field but the key.
    public PolicyEffect isReadableOnVisibleRows(FieldMetadata field) {
        return decide(PermissionType.READ, PolicyTarget.field(field.getEntityMetadata(), field), null,
                field instanceof KeyFieldMetadata
                        ? Set.of(PolicyEffect.ALLOW)
                        : Set.of(PolicyEffect.ALLOW, PolicyEffect.DENY));
    }

    /// @param countWithoutRow which conditional rules on whole rows apply to a READ of a field although
    ///                        there is no {@code row} to test them on
    private PolicyEffect decide(PermissionType action, PolicyTarget target, SpeedyEntity row,
                                Set<PolicyEffect> countWithoutRow) {
        String entityName = target.entity().getName();
        String fieldName = target.field() == null ? null : target.field().getOutputPropertyName();

        boolean anyAllow = false;
        boolean anyDeny = false;
        for (SpeedyPolicy rule : document.speedyPolicies()) {
            if (!rule.getActions().contains(action)) {
                continue;
            }
            if (!resourceMatches(rule, entityName, fieldName)) {
                continue;
            }

            boolean applies;
            if (rule.conditions().isEmpty()) {
                applies = true;
            } else if (action == PermissionType.READ && target.field() != null
                    && !hasWholeEntityResourceMatch(rule, entityName)) {
                // Field-level READ visibility is unconditional: a rule scoped to one specific
                // field never gates on row data. Only a whole-entity (row-level) rule's condition
                // may do that — it determines which rows are visible at all; every visible row's
                // fields are then governed by unconditional grants/denies only.
                applies = false;
            } else if (row == null) {
                // For a READ of a field, only whole-entity rules get here.
                applies = countWithoutRow.contains(rule.effect());
            } else {
                applies = appliesTo(rule, new ConditionContext(row, variables, target.entity()));
            }
            if (!applies) {
                continue;
            }

            if (rule.effect() == PolicyEffect.DENY) {
                anyDeny = true;
            } else {
                anyAllow = true;
            }
        }
        if (anyDeny) {
            return PolicyEffect.DENY;
        }
        if (anyAllow) {
            return PolicyEffect.ALLOW;
        }
        return document.defaultEffect();
    }

    private boolean appliesTo(SpeedyPolicy rule, ConditionContext ctx) {
        ConditionResult result = ConditionResult.MET;
        for (QueryCondition condition : rule.conditions()) {
            result = result.and(condition.evaluate(ctx));
        }
        if (result != ConditionResult.UNDECIDED || rule.effect() != PolicyEffect.DENY) {
            return result == ConditionResult.MET;
        }
        if (reportedAsUndecided.add(rule)) {
            LOGGER.warn("Deny rule '{}' applies to rows of '{}' although its condition cannot be decided: it does not "
                    + "fit the entity, or uses a variable that is not set", rule.id(), ctx.entityMetadata().getName());
        }
        return true;
    }

    /// The no-row overload. For a field-level READ this is the query-time "readable on every row"
    /// check, identical to calling the row-bearing overload with {@code row = null}. For
    /// an entity-level target this is the pre-flight "zero access at all" gate: an unconditional
    /// whole-entity DENY blocks immediately because it overrides every field grant; otherwise, a
    /// deny-by-default policy is only overcome by having at least one Allow rule for the entity —
    /// conditional grants included, since they may still grant access once a row is available.
    public PolicyEffect isAuthorized(PermissionType action, PolicyTarget target) {
        if (target.field() != null) {
            return isAuthorized(action, target, null);
        }
        String entityName = target.entity().getName();
        boolean anyAllow = false;
        for (SpeedyPolicy rule : document.speedyPolicies()) {
            if (!rule.getActions().contains(action)) {
                continue;
            }
            if (rule.effect() == PolicyEffect.DENY && rule.conditions().isEmpty()
                    && hasWholeEntityResourceMatch(rule, entityName)) {
                return PolicyEffect.DENY;
            }
            if (rule.effect() == PolicyEffect.ALLOW && resourceMatches(rule, entityName, null)) {
                anyAllow = true;
            }
        }
        return anyAllow ? PolicyEffect.ALLOW : document.defaultEffect();
    }

    /// The entity fields any {@code action} rule (ALLOW or DENY) tests in a row condition for
    /// {@code entity}. A write whose outcome turns on one of these fields leaks information about
    /// it through success/failure — most sharply in per-item bulk responses — so the caller must be
    /// able to read the field plainly; {@code WriteRequestPolicyHandler} enforces that using this
    /// list. Depends only on the policy document, never on a row, so the check it drives is constant
    /// per caller and cannot itself become an oracle.
    public List<QueryField> writeConditionFields(EntityMetadata entity, PermissionType action)
            throws SpeedyHttpException {
        String entityName = entity.getName();
        List<QueryField> fields = new ArrayList<>();
        for (SpeedyPolicy rule : document.speedyPolicies()) {
            if (!rule.getActions().contains(action)) {
                continue;
            }
            if (!resourceMatches(rule, entityName, null)) {
                continue;
            }
            for (QueryCondition condition : rule.conditions()) {
                fields.addAll(condition.referencedFields(entity));
            }
        }
        return fields;
    }

    /// The fields the row conditions of {@code action} rules read when they decide about a row of
    /// {@code entity}: what a row must hold before it is handed to {@link #isAuthorized}. Leaves out
    /// the conditions that never take part in that decision: one that does not fit the entity, and for
    /// READ one on a field-specific selector.
    public List<QueryField> rowConditionFields(EntityMetadata entity, PermissionType action) {
        String entityName = entity.getName();
        List<QueryField> fields = new ArrayList<>();
        for (SpeedyPolicy rule : document.speedyPolicies()) {
            boolean decidesAboutRows = action == PermissionType.READ
                    ? hasWholeEntityResourceMatch(rule, entityName)
                    : resourceMatches(rule, entityName, null);
            if (!decidesAboutRows || !rule.getActions().contains(action)) {
                continue;
            }
            for (QueryCondition condition : rule.conditions()) {
                try {
                    fields.addAll(condition.referencedFields(entity));
                } catch (SpeedyHttpException e) {
                    // Undecided for every row, whatever the row holds. QueryCondition has logged it.
                }
            }
        }
        return fields;
    }

    /// Row-scoped READ Allow conditions for {@code entity}, translated into a query condition for
    /// WHERE-injection so rows the caller cannot read never come back from the database. Only
    /// whole-entity selectors are considered — a field-specific rule's condition never
    /// contributes here, keeping row visibility independent of field visibility. Returns an empty
    /// list — meaning "inject nothing, don't restrict" — if there is no such rule, or if an
    /// unconditional Allow rule already grants every row. A condition that cannot be decided finds no
    /// row, so that not even the keys and the number of the other rows are disclosed.
    public List<Condition> rowVisibilityConditions(EntityMetadata entity) {
        String entityName = entity.getName();
        List<SpeedyPolicy> readAllows = new ArrayList<>();
        for (SpeedyPolicy rule : document.speedyPolicies()) {
            if (rule.effect() != PolicyEffect.ALLOW) {
                continue;
            }
            if (!rule.getActions().contains(PermissionType.READ)) {
                continue;
            }
            if (hasWholeEntityResourceMatch(rule, entityName)) {
                readAllows.add(rule);
            }
        }
        if (readAllows.isEmpty()) {
            return List.of();
        }
        boolean hasUnconditional = readAllows.stream().anyMatch(r -> r.conditions().isEmpty());
        if (hasUnconditional) {
            return List.of();
        }

        List<Condition> orBranches = new ArrayList<>();
        for (SpeedyPolicy rule : readAllows) {
            ConditionContext ctx = new ConditionContext(null, variables, entity);
            List<Condition> translated = new ArrayList<>();
            for (QueryCondition condition : rule.conditions()) {
                translated.add(condition.toQueryCondition(ctx));
            }
            orBranches.add(translated.size() == 1 ? translated.get(0) : and(translated));
        }
        return List.of(orBranches.size() == 1 ? orBranches.get(0) : or(orBranches));
    }

    private static BooleanCondition and(List<Condition> conditions) {
        BooleanCondition group = new BooleanConditionImpl(ConditionOperator.AND);
        conditions.forEach(group::addSubCondition);
        return group;
    }

    private static BooleanCondition or(List<Condition> conditions) {
        BooleanCondition group = new BooleanConditionImpl(ConditionOperator.OR);
        conditions.forEach(group::addSubCondition);
        return group;
    }

    /// Whether {@code rule}'s resource selector references this (entity, field) pair.
    /// {@code fieldName == null} matches a selector for the entity, whole-entity or
    /// field-specific alike (used for entity-level questions); a non-null {@code fieldName}
    /// requires a selector that actually covers that field.
    private static boolean resourceMatches(SpeedyPolicy rule, String entityName, String fieldName) {
        String selector = rule.getResource();
        return fieldName == null
                ? selectorMatchesEntity(selector, entityName)
                : selectorMatches(selector, entityName, fieldName);
    }

    /// Whether {@code rule}'s selector is specifically whole-entity ({@code Entity} or
    /// {@code Entity.*}), as opposed to merely referencing the entity via a field-specific selector.
    private static boolean hasWholeEntityResourceMatch(SpeedyPolicy rule, String entityName) {
        String selector = rule.getResource();
        return selectorMatchesEntity(selector, entityName) && selectorIsWholeEntity(selector);
    }

    /// A selector's entity is everything before the first {@code '.'} (or the whole token if
    /// there is none).
    private static boolean selectorMatchesEntity(String selector, String entityName) {
        int dot = selector.indexOf('.');
        String entity = dot < 0 ? selector : selector.substring(0, dot);
        return entity.equals(entityName);
    }

    /// {@code "Entity"} and {@code "Entity.*"} cover every field; {@code "Entity.field"} covers
    /// only that field.
    private static boolean selectorMatches(String selector, String entityName, String fieldName) {
        if (!selectorMatchesEntity(selector, entityName)) {
            return false;
        }
        return selectorIsWholeEntity(selector) || selector.substring(selector.indexOf('.') + 1).equals(fieldName);
    }

    private static boolean selectorIsWholeEntity(String selector) {
        int dot = selector.indexOf('.');
        return dot < 0 || "*".equals(selector.substring(dot + 1));
    }
}

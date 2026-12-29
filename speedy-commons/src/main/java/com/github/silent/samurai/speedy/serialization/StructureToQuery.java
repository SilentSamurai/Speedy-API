package com.github.silent.samurai.speedy.serialization;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.request.StructureReader;
import com.github.silent.samurai.speedy.interfaces.request.StructureReader.Kind;
import com.github.silent.samurai.speedy.interfaces.query.BinaryCondition;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.Condition;
import com.github.silent.samurai.speedy.interfaces.query.Expression;
import com.github.silent.samurai.speedy.interfaces.query.Identifier;
import com.github.silent.samurai.speedy.interfaces.query.Literal;
import com.github.silent.samurai.speedy.interfaces.query.QueryField;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.interfaces.query.VariableRef;
import com.github.silent.samurai.speedy.models.SpeedyBoolean;
import com.github.silent.samurai.speedy.models.SpeedyCollection;
import com.github.silent.samurai.speedy.models.SpeedyQueryImpl;
import com.github.silent.samurai.speedy.models.SpeedyText;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.parser.ConditionFactory;

import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

/// Format-agnostic {@code $query} parser: owns the whole structural traversal of a query
/// body (the {@code $where} boolean condition tree with {@code $or}/{@code $and}, per-field
/// operator handling, {@code $orderBy}, {@code $page}, {@code $expand}, {@code $select}) and
/// assembles a {@link SpeedyQuery}. It drives a streaming {@link StructureReader} — no
/// document tree — and the only format-specific step is leaf decoding, delegated to
/// {@link StructureReader#readField}. The read-side mirror of {@link SpeedyToStructure} and the
/// query-shaped sibling of {@link StructureToSpeedy}.
///
/// Clauses are dispatched in document order (each writes an independent part of the query),
/// and a condition object treats {@code $or}/{@code $and} as a logical group that must be the
/// **only** key of its object — a single-key lookahead is therefore enough and no per-object
/// buffering is needed.
///
/// {@link #parseCondition} exposes just the condition-tree grammar (no {@code $select}/
/// {@code $orderBy}/{@code $page}/{@code $expand}) so callers with a standalone condition body —
/// e.g. an ABAC policy's {@code QueryCondition} — get the exact same {@code $or}/{@code $and}/
/// operator/{@code ${variable}} grammar real request filters use, instead of a second parser.
///
/// Stateless and thread-safe; the same instance can serve every request.
public class StructureToQuery {

    /// Parses a standalone condition body (the reader's root value, not wrapped in a
    /// {@code $where} key) into a {@link BooleanCondition} against {@code entity}.
    public BooleanCondition parseCondition(EntityMetadata entity, StructureReader r) throws SpeedyHttpException {
        if (r.beginObject() != Kind.OBJECT) {
            throw new BadRequestException("condition body must be an object");
        }
        return parseBoolean(new ConditionFactory(entity), r);
    }

    public SpeedyQuery parse(EntityMetadata entity, StructureReader r,
                             int maxPageSize, int defaultPageSize) throws SpeedyHttpException {
        SpeedyQueryImpl query = new SpeedyQueryImpl(entity);
        query.setMaxPageSize(maxPageSize);
        query.addPageSize(Math.min(defaultPageSize, maxPageSize));
        ConditionFactory conditionFactory = query.getConditionFactory();

        if (r.beginObject() != Kind.OBJECT) {
            throw new BadRequestException("query body must be an object");
        }
        String key;
        while ((key = r.nextKey()) != null) {
            switch (key) {
                case "$from", "from" -> {
                    // The caller supplies the entity; the body value is only validated.
                    if (r.textValue() == null) {
                        throw new BadRequestException("$from must be a string");
                    }
                }
                case "$select", "select" -> buildSelect(query, r);
                case "$where", "where" -> {
                    if (r.currentKind() != Kind.OBJECT) {
                        throw new BadRequestException("$where must be an object");
                    }
                    query.setWhere(parseBoolean(conditionFactory, r));
                }
                case "$orderBy", "orderBy" -> buildOrderBy(query, r);
                case "$page", "page" -> buildPaging(query, r);
                case "$expand", "expand" -> buildExpand(query, r);
                // Without this, a misspelled $where would find every row.
                default -> throw new BadRequestException("Unknown clause '" + key
                        + "'; $query knows $from, $where, $select, $expand, $orderBy and $page");
            }
        }
        query.setType(SpeedyRequestType.QUERY);
        return query;
    }

    /// Reads a condition object (the cursor is positioned on its opening token). Returns a
    /// logical group when the sole key is {@code $or}/{@code $and}, otherwise an {@code AND}
    /// of the field conditions in the object.
    BooleanCondition parseBoolean(ConditionFactory cf, StructureReader r) throws SpeedyHttpException {
        String first = r.nextKey();
        if (first == null) {
            return new BooleanConditionImpl(ConditionOperator.AND);
        }
        if (isLogicalKey(first)) {
            return parseLogicalGroup(isOrKey(first) ? ConditionOperator.OR : ConditionOperator.AND, cf, r);
        }
        BooleanCondition and = new BooleanConditionImpl(ConditionOperator.AND);
        and.addSubCondition(captureBinary(first, cf, r));
        String fieldName;
        while ((fieldName = r.nextKey()) != null) {
            if (isLogicalKey(fieldName)) {
                throw new BadRequestException("$or/$and must be the only key of a condition object");
            }
            and.addSubCondition(captureBinary(fieldName, cf, r));
        }
        return and;
    }

    private static boolean isOrKey(String key) {
        return "$or".equals(key) || "or".equals(key);
    }

    private static boolean isAndKey(String key) {
        return "$and".equals(key) || "and".equals(key);
    }

    private static boolean isLogicalKey(String key) {
        return isOrKey(key) || isAndKey(key);
    }

    /// Parses the value of a {@code $or}/{@code $and} key — an array of condition objects
    /// (combined with {@code op}) or a single object treated as an {@code AND} field-map — and
    /// enforces that the logical key was the only key of its enclosing object.
    private BooleanCondition parseLogicalGroup(ConditionOperator op, ConditionFactory cf, StructureReader r)
            throws SpeedyHttpException {
        BooleanCondition result;
        Kind kind = r.currentKind();
        if (kind == Kind.ARRAY) {
            result = new BooleanConditionImpl(op);
            Kind elem;
            while ((elem = r.nextElement()) != null) {
                if (elem != Kind.OBJECT) {
                    throw new BadRequestException("Invalid query ");
                }
                result.addSubCondition(parseBoolean(cf, r));
            }
        } else if (kind == Kind.OBJECT) {
            result = parseAndFieldMap(cf, r);
        } else {
            throw new BadRequestException("Invalid query");
        }
        requireAlternatives(op, result);
        if (r.nextKey() != null) {
            throw new BadRequestException("$or/$and must be the only key of a condition object");
        }
        return result;
    }

    /// Any row meets all of no conditions, but none meets one of no conditions. A list of alternatives
    /// that turned out empty is most likely a mistake, so it is reported instead of finding nothing.
    private static void requireAlternatives(ConditionOperator op, BooleanCondition group) throws BadRequestException {
        if (op == ConditionOperator.OR && group.getConditions().isEmpty()) {
            throw new BadRequestException("$or needs at least one condition");
        }
    }

    private BooleanCondition parseAndFieldMap(ConditionFactory cf, StructureReader r) throws SpeedyHttpException {
        BooleanCondition and = new BooleanConditionImpl(ConditionOperator.AND);
        String fieldName;
        while ((fieldName = r.nextKey()) != null) {
            and.addSubCondition(captureBinary(fieldName, cf, r));
        }
        return and;
    }

    /// Builds a condition for {@code fieldName} from the current value token: a scalar
    /// shorthand ({@code $isnull}/{@code $isnotnull} or an {@code EQ}), or an operator object
    /// ({@code {"$gt": …}} or {@code {"$or": [...]}}). Port of the legacy
    /// {@code captureSingleBinaryQuery}, extended to allow a field-scoped logical group.
    private Condition captureBinary(String fieldName, ConditionFactory cf, StructureReader r)
            throws SpeedyHttpException {
        QueryField queryField = cf.createQueryField(fieldName);
        FieldMetadata metadata = queryField.getMetadataForParsing();
        Kind kind = r.currentKind();
        if (kind == Kind.OBJECT) {
            return captureFieldCondition(queryField, metadata, cf, r);
        }
        if (kind == Kind.ARRAY) {
            throw new BadRequestException("Invalid query");
        }
        String text = r.textValue();
        if (text != null) {
            if ("$isnull".equals(text)) {
                return cf.createBiCondition(queryField, ConditionOperator.ISNULL, new Literal(new SpeedyBoolean(true)));
            }
            if ("$isnotnull".equals(text)) {
                return cf.createBiCondition(queryField, ConditionOperator.ISNOTNULL, new Literal(new SpeedyBoolean(true)));
            }
        }
        Expression expression = buildExpression(metadata, cf, r);
        return cf.createBiCondition(queryField, ConditionOperator.EQ, expression);
    }

    /// Reads a field's predicate object (the cursor is positioned on its opening token, no key
    /// read yet). A sole {@code $or}/{@code $and} key groups nested predicates for the same
    /// field with that operator (see {@link #captureFieldLogicalGroup}); otherwise the object's
    /// single key is read as an operator (see {@link #captureOperatorValue}) — a second key in
    /// that case is rejected, mirroring the top-level {@code $or}/{@code $and} exclusivity rule.
    private Condition captureFieldCondition(QueryField queryField, FieldMetadata metadata,
                                             ConditionFactory cf, StructureReader r) throws SpeedyHttpException {
        String firstKey = r.nextKey();
        if (firstKey == null) {
            throw new BadRequestException("Invalid query");
        }
        if (isLogicalKey(firstKey)) {
            Condition group = captureFieldLogicalGroup(
                    isOrKey(firstKey) ? ConditionOperator.OR : ConditionOperator.AND, queryField, metadata, cf, r);
            if (r.nextKey() != null) {
                throw new BadRequestException("$or/$and must be the only key of a condition object");
            }
            return group;
        }
        BinaryCondition condition = captureOperatorValue(firstKey, queryField, metadata, cf, r);
        // Multiple operators on the same field are not supported — reject explicitly
        // instead of silently dropping all but the first.
        if (r.nextKey() != null) {
            throw new BadRequestException(
                    "Field '" + queryField.getMetadataForParsing().getOutputPropertyName()
                            + "' has multiple operators in a single condition object; combine them with $and instead");
        }
        return condition;
    }

    /// Parses the value of a field-level {@code $or}/{@code $and} key — an array of nested
    /// predicate objects for the same field, combined with {@code op}. Elements may themselves
    /// be logical groups, so {@code $or}/{@code $and} can nest arbitrarily while staying pinned
    /// to {@code queryField}.
    private BooleanCondition captureFieldLogicalGroup(ConditionOperator op, QueryField queryField,
                                                       FieldMetadata metadata, ConditionFactory cf, StructureReader r)
            throws SpeedyHttpException {
        if (r.currentKind() != Kind.ARRAY) {
            throw new BadRequestException("Invalid query");
        }
        BooleanCondition result = new BooleanConditionImpl(op);
        Kind elem;
        while ((elem = r.nextElement()) != null) {
            if (elem != Kind.OBJECT) {
                throw new BadRequestException("Invalid query");
            }
            result.addSubCondition(captureFieldCondition(queryField, metadata, cf, r));
        }
        requireAlternatives(op, result);
        return result;
    }

    /// Builds a single binary condition from an already-read operator symbol and the value
    /// token that follows it.
    private BinaryCondition captureOperatorValue(String operatorSymbol, QueryField queryField, FieldMetadata metadata,
                                                  ConditionFactory cf, StructureReader r) throws SpeedyHttpException {
        ConditionOperator operator = ConditionOperator.fromSymbol(operatorSymbol);
        Kind valueKind = r.currentKind();
        if (operator.doesAcceptMultipleValues() && valueKind == Kind.ARRAY) {
            List<SpeedyValue> values = new LinkedList<>();
            Kind elem;
            while ((elem = r.nextElement()) != null) {
                if (elem == Kind.OBJECT || elem == Kind.ARRAY) {
                    throw new BadRequestException("The list of " + operatorSymbol + " may only contain values");
                }
                if (elem == Kind.VALUE) {
                    values.add(r.readField(metadata));
                } else {
                    r.skipValue(); // null is not equal to anything, so it adds nothing to a list
                }
            }
            return cf.createBiCondition(queryField, operator, new Literal(new SpeedyCollection(values)));
        } else if (operator == ConditionOperator.ISNULL || operator == ConditionOperator.ISNOTNULL) {
            if (!r.isBoolValue()) {
                throw new BadRequestException("$" + operator.name().toLowerCase() + " only accepts a boolean value");
            }
            return cf.createBiCondition(queryField, operator, new Literal(new SpeedyBoolean(r.boolValue())));
        } else if (valueKind == Kind.VALUE || valueKind == Kind.NULL) {
            String text = r.textValue();
            // A pattern is a text, whatever the field holds. Whether the field can have one is checked later.
            Expression expression = operator == ConditionOperator.PATTERN_MATCHING && text != null && !text.startsWith("$")
                    ? new Literal(new SpeedyText(text))
                    : buildExpression(metadata, cf, r);
            return cf.createBiCondition(queryField, operator, expression);
        } else {
            throw new BadRequestException("Invalid query");
        }
    }

    /// A {@code $field}-prefixed string is a field reference ({@link Identifier}); a
    /// {@code ${name}} string is a variable reference ({@link VariableRef}); anything else
    /// is a {@link Literal} decoded by the format. Peeking the text does not advance the cursor,
    /// so the literal branch can still {@link StructureReader#readField} the same token.
    private Expression buildExpression(FieldMetadata metadata, ConditionFactory cf, StructureReader r)
            throws SpeedyHttpException {
        String text = r.textValue();
        if (text != null && text.startsWith("$")) {
            Optional<VariableRef> variable = VariableRef.parse(text);
            if (variable.isPresent()) {
                return variable.get();
            }
            QueryField queryField = cf.createQueryField(text.substring(1));
            cf.validateQueryFieldNotSensitive(queryField);
            return new Identifier(queryField);
        }
        return new Literal(r.readField(metadata));
    }

    private void buildSelect(SpeedyQueryImpl query, StructureReader r) throws SpeedyHttpException {
        Kind kind = r.currentKind();
        if (kind == Kind.ARRAY) {
            Kind elem;
            while ((elem = r.nextElement()) != null) {
                if (elem == Kind.NULL) {
                    r.skipValue();
                } else {
                    applySelect(query, fieldName(elem, "$select", r));
                }
            }
        } else if (kind == Kind.NULL) {
            r.skipValue();
        } else {
            applySelect(query, fieldName(kind, "$select", r));
        }
        if (query.isCountRequest() && !query.getSelect().isEmpty()) {
            throw new BadRequestException(
                    "$select cannot mix '$count' with field names. Use '$count' alone to request a count.");
        }
    }

    private static String fieldName(Kind kind, String clause, StructureReader r) throws SpeedyHttpException {
        String name = kind == Kind.VALUE ? r.textValue() : null;
        if (name == null) {
            throw new BadRequestException(clause + " takes field names only");
        }
        return name;
    }

    private void applySelect(SpeedyQueryImpl query, String value) {
        if ("$count".equals(value)) {
            query.setCountRequest(true);
        } else {
            query.addSelect(value);
        }
    }

    private void buildOrderBy(SpeedyQueryImpl query, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() != Kind.OBJECT) {
            throw new BadRequestException("$orderBy must be an object of field-name -> asc|desc");
        }
        String fieldName;
        while ((fieldName = r.nextKey()) != null) {
            String direction = r.textValue();
            if (direction != null && direction.equalsIgnoreCase("ASC")) {
                query.orderByAsc(fieldName);
            } else if (direction != null && direction.equalsIgnoreCase("DESC")) {
                query.orderByDesc(fieldName);
            } else {
                throw new BadRequestException("order by should be field name: asc|desc");
            }
        }
    }

    void buildPaging(SpeedyQueryImpl query, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() != Kind.OBJECT) {
            throw new BadRequestException("$page must be an object with $index and/or $size");
        }
        String key;
        while ((key = r.nextKey()) != null) {
            switch (key) {
                case "$index", "index" -> {
                    if (r.currentKind() != Kind.NULL) {
                        query.addPageNo(r.intValue());
                    }
                }
                case "$size", "size" -> {
                    if (r.currentKind() != Kind.NULL) {
                        int pageSize = r.intValue();
                        if (pageSize > query.getMaxPageSize()) {
                            throw new BadRequestException(
                                    "Requested page size " + pageSize + " exceeds maximum allowed page size " + query.getMaxPageSize());
                        }
                        query.addPageSize(pageSize);
                    }
                }
                default -> throw new BadRequestException("Unknown property '" + key + "' in $page; it takes $index and $size");
            }
        }
    }

    private void buildExpand(SpeedyQueryImpl query, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() != Kind.ARRAY) {
            throw new BadRequestException("$expand must be an array of field names or dot-separated paths");
        }
        Kind elem;
        while ((elem = r.nextElement()) != null) {
            if (elem == Kind.NULL) {
                r.skipValue();
            } else {
                String value = fieldName(elem, "$expand", r);
                validateExpansionPath(value);
                query.addExpand(value);
            }
        }
    }

    private void validateExpansionPath(String expansion) throws BadRequestException {
        if (expansion.contains(".")) {
            String[] parts = expansion.split("\\.");
            if (parts.length < 2) {
                throw new BadRequestException("Invalid expansion path: " + expansion);
            }
            for (String part : parts) {
                if (part.trim().isEmpty()) {
                    throw new BadRequestException("Invalid expansion path: " + expansion + " - empty segment");
                }
            }
        }
    }
}

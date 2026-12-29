package com.github.silent.samurai.speedy.serialization;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.DateUnit;
import com.github.silent.samurai.speedy.enums.OrderByOperator;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.request.StructureReader;
import com.github.silent.samurai.speedy.interfaces.request.StructureReader.Kind;
import com.github.silent.samurai.speedy.models.SpeedyQueryImpl;
import com.github.silent.samurai.speedy.models.aggregate.Aggregate;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.GroupField;
import com.github.silent.samurai.speedy.models.aggregate.HavingCondition;
import com.github.silent.samurai.speedy.models.aggregate.SortKey;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.parser.ConditionFactory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/// Parses the body of an {@code $aggregate} request, in any format, into an {@link AggregateQuery}.
/// {@code $where} and {@code $page} are read by {@link StructureToQuery}, so they mean the same as in
/// {@code $query}.
///
/// A {@code null} counts as "not sent" everywhere but in {@code $where}, because generated clients send
/// one for every property that was not set. An unknown clause is refused: a misspelled {@code $groupBy}
/// would otherwise return one number that looks right.
///
/// Stateless and thread-safe.
public class StructureToAggregate {

    public static final int MAX_GROUP_FIELDS = 5;
    public static final int MAX_AGGREGATES = 10;

    /// The names become keys of the response, also in XML.
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    /// More digits than any number a database calculates with. A short text such as 1e999999999 would
    /// need a gigabyte once written out.
    private static final int MAX_DIGITS = 38;
    private static final Set<ConditionOperator> COMPARISONS = EnumSet.of(ConditionOperator.EQ, ConditionOperator.NEQ,
            ConditionOperator.LT, ConditionOperator.LTE, ConditionOperator.GT, ConditionOperator.GTE);

    private final StructureToQuery queryParser = new StructureToQuery();

    public AggregateQuery parse(EntityMetadata entity, StructureReader r, int maxPageSize, int defaultPageSize)
            throws SpeedyHttpException {
        SpeedyQueryImpl paging = new SpeedyQueryImpl(entity);
        paging.setMaxPageSize(maxPageSize);
        paging.addPageSize(Math.min(defaultPageSize, maxPageSize));
        ConditionFactory fields = paging.getConditionFactory();

        BooleanCondition where = new BooleanConditionImpl(ConditionOperator.AND);
        Map<String, GroupField> groupBy = Map.of();
        Map<String, Aggregate> aggregates = Map.of();
        HavingCondition having = null;
        Map<String, OrderByOperator> orderBy = Map.of();

        if (r.beginObject() != Kind.OBJECT) {
            throw new BadRequestException("$aggregate body must be an object");
        }
        String clause;
        while ((clause = r.nextKey()) != null) {
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            switch (clause) {
                case "$from", "from" -> {
                    // The URL names the entity; the body value is only validated.
                    if (r.textValue() == null) {
                        throw new BadRequestException("$from must be a string");
                    }
                }
                case "$where", "where" -> {
                    requireObject(r, "$where");
                    where = queryParser.parseBoolean(fields, r);
                }
                case "$groupBy", "groupBy" -> groupBy = parseGroupBy(fields, r);
                case "$aggregate", "aggregate" -> aggregates = parseAggregates(fields, r);
                case "$having", "having" -> {
                    requireObject(r, "$having");
                    having = parseHaving(r);
                }
                case "$orderBy", "orderBy" -> orderBy = parseOrderBy(r);
                case "$page", "page" -> queryParser.buildPaging(paging, r);
                default -> throw new BadRequestException("Unknown clause '" + clause
                        + "'; $aggregate knows $where, $groupBy, $aggregate, $having, $orderBy and $page");
            }
        }

        if (aggregates.isEmpty()) {
            throw new BadRequestException("$aggregate must name at least one number to calculate, "
                    + "such as {\"orders\": {\"function\": \"count\"}}");
        }
        for (String name : aggregates.keySet()) {
            if (groupBy.containsKey(name)) {
                throw new BadRequestException("'" + name + "' is a field in $groupBy, so it cannot be a name in $aggregate");
            }
        }
        requireKnownNames(having, aggregates);
        return new AggregateQuery(entity, where, List.copyOf(groupBy.values()), List.copyOf(aggregates.values()), having,
                resolveOrder(orderBy, fields, groupBy, aggregates), paging.getPageInfo());
    }

    /// An array of {@code {"field", "unit"}} objects. A single object is accepted for one field: in XML
    /// the two look the same.
    private Map<String, GroupField> parseGroupBy(ConditionFactory fields, StructureReader r) throws SpeedyHttpException {
        Map<String, GroupField> groupBy = new LinkedHashMap<>();
        if (r.currentKind() == Kind.OBJECT) {
            addGroupField(groupBy, fields, r);
            return groupBy;
        }
        if (r.currentKind() != Kind.ARRAY) {
            throw invalidGroupBy();
        }
        Kind element;
        while ((element = r.nextElement()) != null) {
            if (element == Kind.NULL) {
                r.skipValue();
                continue;
            }
            if (element != Kind.OBJECT) {
                throw invalidGroupBy();
            }
            addGroupField(groupBy, fields, r);
        }
        return groupBy;
    }

    private void addGroupField(Map<String, GroupField> groupBy, ConditionFactory fields, StructureReader r)
            throws SpeedyHttpException {
        Map<String, String> properties = readTexts(r, "$groupBy", "field", "unit");
        String path = properties.get("field");
        if (path == null) {
            throw invalidGroupBy();
        }
        String unit = properties.get("unit");
        GroupField groupField = new GroupField(fields.createQueryField(path), unit == null ? null : DateUnit.fromWireName(unit));
        if (groupBy.put(groupField.name(), groupField) != null) {
            throw new BadRequestException("Field '" + groupField.name() + "' is in $groupBy more than once");
        }
        if (groupBy.size() > MAX_GROUP_FIELDS) {
            throw new BadRequestException("$groupBy takes at most " + MAX_GROUP_FIELDS + " fields");
        }
    }

    private static BadRequestException invalidGroupBy() {
        return new BadRequestException("$groupBy must be an array of objects such as "
                + "{\"field\": \"createdAt\", \"unit\": \"month\"}");
    }

    private Map<String, Aggregate> parseAggregates(ConditionFactory fields, StructureReader r) throws SpeedyHttpException {
        requireObject(r, "$aggregate");
        Map<String, Aggregate> aggregates = new LinkedHashMap<>();
        String name;
        while ((name = r.nextKey()) != null) {
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            if (!NAME.matcher(name).matches() || "and".equals(name) || "or".equals(name)) {
                throw new BadRequestException("'" + name + "' cannot be a name in $aggregate; use up to 64 letters, "
                        + "digits and underscores, starting with a letter or an underscore");
            }
            requireObject(r, "'" + name + "' in $aggregate");
            if (aggregates.put(name, parseAggregate(name, fields, r)) != null) {
                throw new BadRequestException("'" + name + "' is in $aggregate more than once");
            }
            if (aggregates.size() > MAX_AGGREGATES) {
                throw new BadRequestException("$aggregate takes at most " + MAX_AGGREGATES + " entries");
            }
        }
        return aggregates;
    }

    private Aggregate parseAggregate(String name, ConditionFactory fields, StructureReader r) throws SpeedyHttpException {
        Map<String, String> properties = readTexts(r, "'" + name + "' in $aggregate", "function", "field");
        if (properties.get("function") == null) {
            throw new BadRequestException("'" + name + "' in $aggregate needs a function");
        }
        AggregateFunction function = AggregateFunction.fromWireName(properties.get("function"));
        String path = properties.get("field");
        if (path == null && function != AggregateFunction.COUNT) {
            throw new BadRequestException("'" + name + "' in $aggregate needs a field: only count works without one");
        }
        return new Aggregate(name, function, path == null ? null : fields.createQueryField(path));
    }

    /// Reads an object whose properties are all texts.
    private static Map<String, String> readTexts(StructureReader r, String where, String... known)
            throws SpeedyHttpException {
        Map<String, String> properties = new LinkedHashMap<>();
        String property;
        while ((property = r.nextKey()) != null) {
            if (!List.of(known).contains(property)) {
                throw new BadRequestException("Unknown property '" + property + "' for " + where
                        + "; it takes " + String.join(" and ", known));
            }
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            String value = r.textValue();
            if (value == null) {
                throw new BadRequestException("'" + property + "' must be a text for " + where);
            }
            properties.put(property, value);
        }
        return properties;
    }

    // ---- $having ----

    /// Reads a condition object: comparisons, all of which must hold, or one {@code $and} / {@code $or}.
    /// Returns {@code null} if it holds no condition.
    private HavingCondition parseHaving(StructureReader r) throws SpeedyHttpException {
        List<HavingCondition> parts = new ArrayList<>();
        HavingCondition group = null;
        int keys = 0;
        String key;
        while ((key = r.nextKey()) != null) {
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            keys++;
            switch (key) {
                case "$or", "or" -> group = parseGroup(ConditionOperator.OR, r);
                case "$and", "and" -> group = parseGroup(ConditionOperator.AND, r);
                default -> parts.add(parseComparison(key, r));
            }
            if (keys > 1 && parts.size() < keys) {
                throw new BadRequestException("$or/$and must be the only key of a condition object");
            }
        }
        return group != null ? group : combined(ConditionOperator.AND, parts);
    }

    private HavingCondition parseGroup(ConditionOperator operator, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() != Kind.ARRAY) {
            throw new BadRequestException("$or/$and in $having must be an array of conditions");
        }
        List<HavingCondition> parts = new ArrayList<>();
        Kind element;
        while ((element = r.nextElement()) != null) {
            if (element != Kind.OBJECT) {
                throw new BadRequestException("$or/$and in $having must be an array of conditions");
            }
            HavingCondition part = parseHaving(r);
            if (part != null) {
                parts.add(part);
            }
        }
        if (operator == ConditionOperator.OR && parts.isEmpty()) {
            throw new BadRequestException("$or needs at least one condition"); // As in $where.
        }
        return combined(operator, parts);
    }

    private static HavingCondition combined(ConditionOperator operator, List<HavingCondition> parts) {
        if (parts.isEmpty()) {
            return null;
        }
        return parts.size() == 1 ? parts.get(0) : new HavingCondition.Combined(operator, parts);
    }

    private HavingCondition parseComparison(String name, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() == Kind.VALUE) {
            return new HavingCondition.Compare(name, ConditionOperator.EQ, readNumber(name, r));
        }
        requireObject(r, "'" + name + "' in $having");
        HavingCondition comparison = null;
        String symbol;
        while ((symbol = r.nextKey()) != null) {
            ConditionOperator operator = ConditionOperator.fromSymbol(symbol);
            if (!COMPARISONS.contains(operator)) {
                throw new BadRequestException("Operator '" + symbol + "' cannot be used in $having");
            }
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            if (comparison != null) {
                throw new BadRequestException("'" + name
                        + "' has multiple operators in a single condition object; combine them with $and instead");
            }
            comparison = new HavingCondition.Compare(name, operator, readNumber(name, r));
        }
        if (comparison == null) {
            throw new BadRequestException("'" + name + "' in $having needs an operator and a number");
        }
        return comparison;
    }

    private static BigDecimal readNumber(String name, StructureReader r) throws SpeedyHttpException {
        if (r.currentKind() != Kind.VALUE) {
            throw new BadRequestException("'" + name + "' in $having can only be compared to a number");
        }
        BigDecimal number = r.decimalValue();
        if (number.precision() > MAX_DIGITS || Math.abs((long) number.scale()) > MAX_DIGITS) {
            throw new BadRequestException("The number for '" + name + "' in $having has too many digits");
        }
        return number;
    }

    private static void requireKnownNames(HavingCondition condition, Map<String, Aggregate> aggregates)
            throws BadRequestException {
        if (condition instanceof HavingCondition.Combined group) {
            for (HavingCondition part : group.parts()) {
                requireKnownNames(part, aggregates);
            }
        } else if (condition instanceof HavingCondition.Compare comparison && !aggregates.containsKey(comparison.name())) {
            throw new BadRequestException("'" + comparison.name() + "' in $having is not a name in $aggregate; "
                    + "conditions on fields belong in $where");
        }
    }

    // ---- $orderBy ----

    private static Map<String, OrderByOperator> parseOrderBy(StructureReader r) throws SpeedyHttpException {
        requireObject(r, "$orderBy");
        Map<String, OrderByOperator> orderBy = new LinkedHashMap<>();
        String name;
        while ((name = r.nextKey()) != null) {
            if (r.currentKind() == Kind.NULL) {
                r.skipValue();
                continue;
            }
            String direction = r.textValue();
            if ("ASC".equalsIgnoreCase(direction)) {
                orderBy.put(name, OrderByOperator.ASC);
            } else if ("DESC".equalsIgnoreCase(direction)) {
                orderBy.put(name, OrderByOperator.DESC);
            } else {
                throw new BadRequestException("order by should be name: asc|desc");
            }
        }
        return orderBy;
    }

    /// Needs the whole body, because {@code $orderBy} may come before what it names.
    private static List<SortKey> resolveOrder(Map<String, OrderByOperator> orderBy, ConditionFactory fields,
                                              Map<String, GroupField> groupBy, Map<String, Aggregate> aggregates)
            throws SpeedyHttpException {
        List<SortKey> keys = new ArrayList<>();
        for (Map.Entry<String, OrderByOperator> entry : orderBy.entrySet()) {
            String name = entry.getKey();
            if (!aggregates.containsKey(name) && !groupBy.containsKey(name)) {
                // An association may also be named by its entity, so compare what the path leads to.
                name = GroupField.name(fields.createQueryField(name));
            }
            if (!aggregates.containsKey(name) && !groupBy.containsKey(name)) {
                throw new BadRequestException("Groups can only be sorted by " + Stream
                        .concat(groupBy.keySet().stream(), aggregates.keySet().stream())
                        .collect(Collectors.joining(", ")) + ", not by '" + entry.getKey() + "'");
            }
            keys.add(new SortKey(name, entry.getValue()));
        }
        return keys;
    }

    private static void requireObject(StructureReader r, String what) throws SpeedyHttpException {
        if (r.currentKind() != Kind.OBJECT) {
            throw new BadRequestException(what + " must be an object");
        }
    }
}

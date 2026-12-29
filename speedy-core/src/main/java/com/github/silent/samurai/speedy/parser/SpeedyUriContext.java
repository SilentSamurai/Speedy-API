package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.ValueType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.NotFoundException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpRuntimeException;
import com.github.silent.samurai.speedy.interfaces.*;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.query.*;
import com.github.silent.samurai.speedy.conversion.registry.JavaTypeRegistry;
import com.github.silent.samurai.speedy.models.SpeedyCollection;
import com.github.silent.samurai.speedy.models.SpeedyQueryImpl;
import com.github.silent.samurai.speedy.serialization.ScalarInput;
import com.github.silent.samurai.speedy.utils.Speedy;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Slf4j
@Builder
public class SpeedyUriContext {
    private static final List<String> READ_PARAMETERS = List.of(
            "$select", "$expand", "$orderBy", "$orderByAsc", "$orderByDesc", "$pageNo", "$pageSize", "$format");

    private final MetaModel metaModel;
    private final String requestURI;
    /// The Java-type registry used to parse string literals from URL query parameters
    /// into typed SpeedyValue instances via {@link #buildExpression}.
    ///
    /// @see JavaTypeRegistry#parseString(String, Class)
    private final JavaTypeRegistry javaTypeRegistry;
    private final Map<String, List<String>> queryParameters = new LinkedHashMap<>();
    @Builder.Default
    private final int maxPageSize = Integer.MAX_VALUE;
    @Builder.Default
    private final int defaultPageSize = 20;
    @Builder.Default
    private final int maxQueryStringLength = Integer.MAX_VALUE;
    @Builder.Default
    private final int maxFilterCount = Integer.MAX_VALUE;
    private SpeedyQueryImpl speedyQuery;
    /// Set by {@link #parse}.
    @Getter
    private ResourcePath path;

    Expression buildExpression(FieldMetadata metadata, String symbol) throws SpeedyHttpException {
        if (symbol.startsWith("$")) {
            String field = symbol.substring(1);
            QueryField queryField = this.speedyQuery.getConditionFactory().createQueryField(field);
            this.speedyQuery.getConditionFactory().validateQueryFieldNotSensitive(queryField);
            return new Identifier(queryField);
        } else {
            return new Literal(parseLiteral(metadata, symbol));
        }
    }

    /// Parses a filter value. A pair of quotes around it is syntax and is removed; whatever is
    /// inside, including spaces and further quotes, is the value. Types other than text have no use
    /// for surrounding whitespace, so there it is dropped.
    private SpeedyValue parseLiteral(FieldMetadata metadata, String symbol) throws SpeedyHttpException {
        ValueType valueType = metadata.getValueType();
        String literal = unquote(symbol);
        if (valueType != ValueType.TEXT) {
            literal = literal.strip();
        }
        return switch (valueType) {
            case BOOL -> ScalarInput.bool(literal, metadata);
            case INT -> ScalarInput.wholeNumber(ScalarInput.number(literal, metadata), metadata);
            case FLOAT -> ScalarInput.decimal(ScalarInput.number(literal, metadata).doubleValue(), metadata);
            default -> javaTypeRegistry.toSpeedy(javaTypeRegistry.parseString(literal, valueType.javaTypeClass()), valueType);
        };
    }

    private static String unquote(String symbol) {
        if (symbol.length() >= 2) {
            char first = symbol.charAt(0);
            if ((first == '\'' || first == '"') && symbol.charAt(symbol.length() - 1) == first) {
                return symbol.substring(1, symbol.length() - 1);
            }
        }
        return symbol;
    }

    /// Reads a {@code $} parameter that lists field names or paths: comma-separated, repeated, or
    /// both. Names contain neither quotes nor spaces, so those are dropped wherever they appear.
    private static List<String> listParameter(SpeedyUriComponents uriComponents, String name) {
        return uriComponents.getQueryParameters().getOrDefault(name, List.of()).stream()
                .filter(Objects::nonNull)
                .flatMap(value -> Arrays.stream(value.replaceAll("['\" ]", "").split(",")))
                .filter(Predicate.not(String::isEmpty))
                .toList();
    }

    /// @return the query, or {@code null} for {@code /$metadata}, which is about no entity
    public SpeedyQuery parse() throws SpeedyHttpException {
        try {
            return this.process();
        } catch (BadRequestException e) {
            throw e;
        } catch (NotFoundException e) {
            throw new BadRequestException(e.getMessage(), e);
        } catch (SpeedyHttpException e) {
            throw e;
        } catch (SpeedyHttpRuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("Invalid URL", e);
        }
    }

    public SpeedyQuery process() throws SpeedyHttpException {

        this.path = ResourcePath.of(requestURI);
        if (path.entity() == null) {
            return null;
        }

        int decodedLength = URLDecoder.decode(ResourcePath.withoutBasePath(requestURI), StandardCharsets.UTF_8).length();
        if (decodedLength > maxQueryStringLength) {
            throw new BadRequestException(
                    "Query string length " + decodedLength + " exceeds maximum " + maxQueryStringLength);
        }

        SpeedyUriComponents uriComponents = SpeedyUriComponents.parse(requestURI);

        EntityMetadata entityMetadata = this.findEntity();

        this.speedyQuery = new SpeedyQueryImpl(entityMetadata);
        this.speedyQuery.setMaxPageSize(maxPageSize);
        this.speedyQuery.addPageSize(Math.min(defaultPageSize, maxPageSize));

        captureUrlParams(uriComponents);

        processFilters();

        addToOrderList("$orderBy", false);
        addToOrderList("$orderByAsc", false);
        addToOrderList("$orderByDesc", true);

        capturePageInfo(uriComponents);
        captureSelectParams(uriComponents);

        return this.speedyQuery;
    }

    private void capturePageInfo(SpeedyUriComponents uriComponents) throws SpeedyHttpException {
        if (uriComponents.getQueryParameters().containsKey("$pageSize")) {
            String $pageSize = uriComponents.getFirstQueryParameter("$pageSize");
            if ($pageSize != null) try {
                Integer pageSize = javaTypeRegistry.parseString($pageSize.replaceAll("['\" ]", ""), Integer.class);
                Objects.requireNonNull(pageSize);
                if (pageSize > maxPageSize) {
                    throw new BadRequestException(
                            "Requested page size " + pageSize + " exceeds maximum allowed page size " + maxPageSize
                    );
                }
                speedyQuery.addPageSize(pageSize);
            } catch (BadRequestException e) {
                throw e;
            } catch (NumberFormatException e) {
                throw new BadRequestException("Invalid value for $pageSize: '" + $pageSize + "'. Must be an integer.", e);
            }
        }

        if (uriComponents.getQueryParameters().containsKey("$pageNo")) {
            String $pageNo = uriComponents.getFirstQueryParameter("$pageNo");
            if ($pageNo != null) try {
                Integer pageNo = javaTypeRegistry.parseString($pageNo.replaceAll("['\" ]", ""), Integer.class);
                Objects.requireNonNull(pageNo);
                speedyQuery.addPageNo(pageNo);
            } catch (NumberFormatException e) {
                throw new BadRequestException("Invalid value for $pageNo: '" + $pageNo + "'. Must be an integer.", e);
            }
        }

        if (uriComponents.getQueryParameters().containsKey("$format")) {
            String $format = uriComponents.getFirstQueryParameter("$format");
            if ($format != null) {
                speedyQuery.addFormat(javaTypeRegistry.parseString($format.replaceAll("['\" ]", ""), String.class));
            }
        }

        for (String expand : listParameter(uriComponents, "$expand")) {
            speedyQuery.addExpand(expand);
        }
    }

    private void captureSelectParams(SpeedyUriComponents uriComponents) throws BadRequestException {
        for (String select : listParameter(uriComponents, "$select")) {
            if ("$count".equals(select)) {
                speedyQuery.setCountRequest(true);
            } else {
                speedyQuery.addSelect(select);
            }
        }
        if (speedyQuery.isCountRequest() && !speedyQuery.getSelect().isEmpty()) {
            throw new BadRequestException(
                    "$select cannot mix '$count' with field names. Use '$count' alone to request a count.");
        }
    }

    private EntityMetadata findEntity() throws BadRequestException, NotFoundException {
        if (path.entity().isEmpty()) {
            throw new BadRequestException("Invalid URL: Missing resource name in path");
        }
        return metaModel.findEntityMetadata(path.entity());
    }

    public SpeedyQueryImpl getParsedQuery() {
        return speedyQuery;
    }

    private void captureUrlParams(SpeedyUriComponents uriComponents) throws SpeedyHttpException {
        if (!uriComponents.getQueryParameters().isEmpty()) {
            Map<String, List<String>> queryParams = uriComponents.getQueryParameters();
            int filterCount = 0;
            for (Map.Entry<String, List<String>> entry : queryParams.entrySet()) {
                String key = entry.getKey().strip();
                if (key.startsWith("$")) {
                    // Only a plain read takes its query from the URL. Others never looked at these parameters.
                    if (path.action().isEmpty() && !READ_PARAMETERS.contains(key)) {
                        throw new BadRequestException("Unknown parameter '" + key + "'; a GET request knows "
                                + String.join(", ", READ_PARAMETERS));
                    }
                } else {
                    filterCount++;
                    if (filterCount > maxFilterCount) {
                        throw new BadRequestException(
                                "Filter count exceeds maximum " + maxFilterCount);
                    }
                    try {
                        speedyQuery.getConditionFactory().createQueryField(key);
                    } catch (NotFoundException e) {
                        throw new BadRequestException("Unknown query field: '" + key + "' on entity '" + speedyQuery.getFrom().getName() + "'", e);
                    }
                }
                List<String> valueList = entry.getValue()
                        .stream()
                        .filter(Objects::nonNull)
                        .filter(Predicate.not(String::isBlank))
                        .map(String::trim)
                        .map(String::strip)
                        .collect(Collectors.toList());
                if (valueList.isEmpty()) {
                    valueList.add("true");
                }
                queryParameters.put(key, valueList);
            }
        }
    }

    private void processFilters() throws SpeedyHttpException {
        if (!queryParameters.isEmpty()) {
            ConditionFactory conditionFactory = speedyQuery.getConditionFactory();
            for (Map.Entry<String, List<String>> entry : queryParameters.entrySet()) {
                String field = entry.getKey();
                if (field.startsWith("$")) continue;

                QueryField queryField = conditionFactory.createQueryField(field);
                List<String> valueList = entry.getValue();

                if (valueList.isEmpty()) {
                    SpeedyValue speedyValue = Speedy.from(true);
                    BinaryCondition binaryCondition = conditionFactory.createBiCondition(queryField, ConditionOperator.EQ, new Literal(speedyValue));
                    speedyQuery.getWhere().addSubCondition(binaryCondition);
                } else if (valueList.size() == 1) {
                    Expression expression = buildExpression(queryField.getMetadataForParsing(), valueList.get(0));
                    BinaryCondition binaryCondition = conditionFactory.createBiCondition(queryField, ConditionOperator.EQ, expression);
                    speedyQuery.getWhere().addSubCondition(binaryCondition);

                } else {

                    List<SpeedyValue> speedyValueList = new LinkedList<>();
                    for (String value : valueList) {
                        speedyValueList.add(parseLiteral(queryField.getMetadataForParsing(), value));
                    }
                    SpeedyCollection fieldValue = new SpeedyCollection(speedyValueList);
                    BinaryCondition binaryCondition = conditionFactory.createBiCondition(queryField, ConditionOperator.EQ, new Literal(fieldValue));
                    speedyQuery.getWhere().addSubCondition(binaryCondition);

                }
            }
        }
    }

    private void addToOrderList(String queryName, boolean isDesc) throws SpeedyHttpException {
        Map<String, List<String>> queryParams = queryParameters;
        if (queryParams.containsKey(queryName)) {
            List<String> values = queryParams.remove(queryName);
            List<String> fields = values.stream()
                    .map(item -> {
                        try {
                            return javaTypeRegistry.parseString(item.replaceAll("['\" ]", ""), String.class);
                        } catch (SpeedyHttpException e) {
                            throw new SpeedyHttpRuntimeException(e.getStatus(), e.getMessage(), e);
                        }
                    })
                    .flatMap(qry -> Arrays.stream(qry.split(",")))
                    .toList();
            for (String field : fields) {
                if (isDesc) {
                    speedyQuery.orderByDesc(field);
                } else {
                    speedyQuery.orderByAsc(field);
                }
            }
        }
    }

}

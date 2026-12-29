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
import lombok.Setter;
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
    @Getter
    @Setter
    private String actionSuffix;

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

        int decodedLength = URLDecoder.decode(requestURI, StandardCharsets.UTF_8).length();
        if (decodedLength > maxQueryStringLength) {
            throw new BadRequestException(
                    "Query string length " + decodedLength + " exceeds maximum " + maxQueryStringLength);
        }

        SpeedyUriComponents uriComponents = SpeedyUriComponents.parse(withoutBasePath(requestURI));

        EntityMetadata entityMetadata = this.extractEntity(uriComponents);
        this.actionSuffix = this.extractActionSuffix(uriComponents);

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

    /// Drops everything up to and including the Speedy base path. Looks for it in the path only: a
    /// filter value may contain the same text.
    private static String withoutBasePath(String uri) {
        int queryStart = uri.indexOf('?');
        String path = queryStart >= 0 ? uri.substring(0, queryStart) : uri;
        int basePath = path.indexOf(SpeedyConstants.URI);
        return basePath >= 0 ? uri.substring(basePath + SpeedyConstants.URI.length()) : uri;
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

    private EntityMetadata extractEntity(SpeedyUriComponents uriComponents) throws BadRequestException, NotFoundException {
        List<String> pathSegments = uriComponents.getPathSegments();
        if (!pathSegments.isEmpty()) {
            String resourceName = pathSegments.get(0);
            return metaModel.findEntityMetadata(resourceName);
        } else {
            throw new BadRequestException("Invalid URL: Missing resource name in path");
        }
    }

    private String extractActionSuffix(SpeedyUriComponents uriComponents) {
        List<String> pathSegments = uriComponents.getPathSegments();
        return pathSegments.isEmpty() ? "" : pathSegments.get(pathSegments.size() - 1);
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
                    if (uriComponents.getPathSegments().size() == 1 && !READ_PARAMETERS.contains(key)) {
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

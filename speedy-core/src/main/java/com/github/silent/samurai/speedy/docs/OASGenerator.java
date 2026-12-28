package com.github.silent.samurai.speedy.docs;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.DateUnit;
import com.github.silent.samurai.speedy.enums.ValueType;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;

import java.sql.Timestamp;
import java.text.MessageFormat;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

public class OASGenerator {

    private static final String APPLICATION_JSON_UTF8_VALUE = "application/json;charset=UTF-8";

    public static final String LIGHT_ENTITY_NAME = "Light{0}";
    public static final String ENTITY_NAME = "{0}";
    public static final String ENTITY_KEY = "{0}Key";
    public static final String CREATE_REQUEST_NAME = "Create{0}Request";
    public static final String UPDATE_REQUEST_NAME = "Update{0}Request";
    public static final String GET_REQUEST_NAME = "Get{0}Request";
    public static final String AGGREGATE_REQUEST_NAME = "AggregateRequest";
    public static final String AGGREGATE_GROUP_BY_NAME = "AggregateGroupBy";
    public static final String AGGREGATE_VALUE_NAME = "AggregateValue";
    public static final String AGGREGATE_ROW_NAME = "{0}AggregateRow";
    public static final String SORT_DIRECTION_NAME = "SortDirection";
    public static final String QUERY_REQUEST_NAME = "QueryRequest";
    public static final String QUERY_REQUEST_WHERE_NAME = "QueryRequestWhere";


    private static final Map<Class<?>, Schema<?>> PRIMITIVE_TYPE_TO_SCHEMA_MAP = new HashMap<>();

    static {
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(boolean.class, new Schema<>().type("boolean"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(byte.class, new Schema<>().type("integer").format("int8"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(short.class, new Schema<>().type("integer").format("int16"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(int.class, new Schema<>().type("integer").format("int32"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(long.class, new Schema<>().type("integer").format("int64"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(float.class, new Schema<>().type("number").format("float"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(double.class, new Schema<>().type("number").format("double"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(char.class, new Schema<>().type("string").format("char"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(String.class, new Schema<>().type("string"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Boolean.class, new Schema<>().type("boolean"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Byte.class, new Schema<>().type("integer").format("int8"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Short.class, new Schema<>().type("integer").format("int16"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Integer.class, new Schema<>().type("integer").format("int32"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Long.class, new Schema<>().type("integer").format("int64"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Float.class, new Schema<>().type("number").format("float"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Double.class, new Schema<>().type("number").format("double"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Character.class, new Schema<>().type("string").format("char"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(java.sql.Date.class, new Schema<>().type("string").format("date"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(java.util.Date.class, new Schema<>().type("string").format("date"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Instant.class, new Schema<>().type("string").format("date-time"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(Timestamp.class, new Schema<>().type("string").format("date-time"));
        PRIMITIVE_TYPE_TO_SCHEMA_MAP.put(UUID.class, new Schema<>().type("string").format("uuid"));
    }

    public static Schema basicSchema(ValueType valueType) {
        return switch (valueType) {
            case BOOL -> new Schema<>().type("boolean");
            case TEXT -> new Schema<>().type("string");
            // ENUM_ORD means that clients see the enum as a number, however the database stores it.
            case INT, ENUM_ORD -> new Schema<>().type("integer").format("int64");
            case FLOAT -> new Schema<>().type("number").format("double");
            case DATE_TIME, DATE, TIME -> new Schema<>().type("string");
            case OBJECT, COLLECTION, NULL, ZONED_DATE_TIME, ENUM -> new Schema<>().type("string");
        };
    }

    public static Schema generateBasicSchema(FieldMetadata fieldMetadata) {
        return basicSchema(fieldMetadata.getValueType());
    }

    public static Schema createFieldSchema(FieldMetadata fieldMetadata, String associationRef) {
        if (fieldMetadata.isAssociation()) {
            Schema schema = getSchemaRef(getSchemaName(associationRef, fieldMetadata.getAssociationMetadata()));
            if (fieldMetadata.isCollection()) {
                return new Schema<>().type("array").items(schema);
            } else {
                return schema;
            }
        } else {
            return generateBasicSchema(fieldMetadata);
        }
    }

    public static Schema createEntitySchema(EntityMetadata entityMetadata,
                                            Predicate<FieldMetadata> predicate,
                                            String associationFormat,
                                            boolean isRequest) {
        Schema<String> schema = new Schema<>();
        schema.type("object");
        List<String> required = new LinkedList<>();
        for (FieldMetadata fieldMetadata : entityMetadata.getAllFields()) {
            if (predicate.test(fieldMetadata)) {
                Schema fieldSchema = createFieldSchema(fieldMetadata, associationFormat);
                schema.addProperty(fieldMetadata.getOutputPropertyName(), fieldSchema);
                if (isRequest && fieldMetadata.isRequired()) {
                    required.add(fieldMetadata.getOutputPropertyName());
                }
            }
        }
        if (!required.isEmpty()) {
            schema.required(required);
        }
        return schema;
    }

    public static Schema wrapInArray(Schema ref) {
        return new Schema<>().type("array").items(ref);
    }

    public static Schema wrapInPayload(Schema ref) {
        return new Schema<>()
                .type("object")
                .addProperty("payload", ref)
                .addProperty("pageSize", OASGenerator.basicSchema(ValueType.INT))
                .addProperty("pageIndex", OASGenerator.basicSchema(ValueType.INT));
    }

    public static Schema getSchemaRef(String schemaName) {
        return new Schema<>().$ref("#/components/schemas/" + schemaName);
    }

    public static String getSchemaName(String format, EntityMetadata entityMetadata) {
        return MessageFormat.format(format, entityMetadata.getName());
    }

    public static RequestBody getJsonBody(Schema schema) {
        return new RequestBody()
                .content(new Content()
                        .addMediaType(APPLICATION_JSON_UTF8_VALUE, new MediaType()
                                .schema(schema)
                        )
                );
    }

    public static ApiResponse getJsonResponse(String name, Schema schema) {
        return getJsonDocument(name, wrapInPayload(schema));
    }

    private static ApiResponse getJsonDocument(String name, Schema schema) {
        return new ApiResponse()
                .content(new Content()
                        .addMediaType(APPLICATION_JSON_UTF8_VALUE, new MediaType()
                                .schema(schema.name(name).title(name))
                        )
                );
    }

    /// The request of every {@code $aggregate} endpoint. Without the {@code $} in front of the clauses,
    /// which the server accepts too, so that generated clients get plain property names.
    public static Map<String, Schema> aggregateRequestSchemas() {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        schemas.put(AGGREGATE_GROUP_BY_NAME, new Schema<>().type("object")
                .addProperty("field", basicSchema(ValueType.TEXT)
                        .description("Field to group by. May belong to a linked entity, as in category.name."))
                .addProperty("unit", names(Arrays.stream(DateUnit.values()).map(DateUnit::wireName))
                        .description("For a date: the period to group by."))
                .required(List.of("field")));
        schemas.put(AGGREGATE_VALUE_NAME, new Schema<>().type("object")
                .addProperty("function", names(Arrays.stream(AggregateFunction.values()).map(AggregateFunction::wireName)))
                .addProperty("field", basicSchema(ValueType.TEXT)
                        .description("Field to calculate with. Only count works without one."))
                .required(List.of("function")));
        schemas.put(SORT_DIRECTION_NAME, names(Stream.of("asc", "desc")));
        schemas.put(AGGREGATE_REQUEST_NAME, new Schema<>().type("object")
                .addProperty("where", new Schema<>().type("object").additionalProperties(true)
                        .description("Which rows to look at, as in $query."))
                .addProperty("groupBy", wrapInArray(getSchemaRef(AGGREGATE_GROUP_BY_NAME)))
                .addProperty("aggregate", new Schema<>().type("object")
                        .additionalProperties(getSchemaRef(AGGREGATE_VALUE_NAME))
                        .description("The numbers to calculate, each under a name of your choice."))
                .addProperty("having", new Schema<>().type("object").additionalProperties(true)
                        .description("Which groups to return, by the names in aggregate."))
                .addProperty("orderBy", new Schema<>().type("object")
                        .additionalProperties(getSchemaRef(SORT_DIRECTION_NAME))
                        .description("Sort by fields in groupBy or names in aggregate."))
                .addProperty("page", new Schema<>().type("object")
                        .addProperty("index", new Schema<>().type("integer").format("int32"))
                        .addProperty("size", new Schema<>().type("integer").format("int32")))
                .required(List.of("aggregate")));
        return schemas;
    }

    private static Schema names(Stream<String> values) {
        Schema<Object> schema = new Schema<>().type("string");
        values.forEach(schema::addEnumItemObject);
        return schema;
    }

    /// One group. {@code group} has the type of the entity, of which only the fields are set that were
    /// grouped by.
    public static Schema aggregateRowSchema(EntityMetadata entityMetadata) {
        return new Schema<>().type("object")
                .addProperty("group", getSchemaRef(getSchemaName(ENTITY_NAME, entityMetadata)))
                // No format: generators then use a type that keeps all digits.
                .addProperty("totals", new Schema<>().type("object").additionalProperties(new Schema<>().type("number")));
    }

    public static ApiResponse aggregateResponse(EntityMetadata entityMetadata) {
        return getJsonDocument(getSchemaName("{0}AggregateResponse", entityMetadata),
                wrapInPayload(wrapInArray(getSchemaRef(getSchemaName(AGGREGATE_ROW_NAME, entityMetadata))))
                        .addProperty("totalCount", basicSchema(ValueType.INT))
                        .addProperty("totalPages", basicSchema(ValueType.INT)));
    }


    public static void addPrimaryKeyParameter(Operation operation, EntityMetadata entityMetadata) {
        for (KeyFieldMetadata keyField : entityMetadata.getKeyFields()) {
            operation.addParametersItem(
                    new Parameter()
                            .name(keyField.getOutputPropertyName())
                            .description(keyField.getOutputPropertyName() + " field value.")
                            .in("query")
                            .allowEmptyValue(false)
                            .schema(OASGenerator.generateBasicSchema(keyField))
            );
        }
    }


}

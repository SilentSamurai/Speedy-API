# Field References in Speedy

Field references allow you to compare values between different fields in the same entity or related entities. This
powerful feature enables complex queries that would otherwise require multiple database calls or complex joins.

## Overview

A value that starts with `$` refers to another field. This works the same in JSON queries, in GET filters
(`?salePrice=$regularPrice`), and in the Java client's `query(...)`.

## JSON API Usage

### Basic Field Reference

Compare two fields for equality:

```http
POST /speedy/v1/Product/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "salePrice": "$regularPrice"
    }
}
```

This finds products where the sale price equals the regular price.

### Field Reference with Operators

Use any comparison operator with field references:

```http
POST /speedy/v1/Product/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "salePrice": {
            "$lt": "$regularPrice"
        }
    }
}
```

This finds products where the sale price is less than the regular price.

## Java Client Usage

### Basic Field Reference

```java
import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;

Speedy speedy = Speedy.connect("http://localhost:8080");

// Compare two fields for equality
speedy.query("Product")
    .where(condition("salePrice", eq("$regularPrice")))
    .execute();
```

### Field Reference with Comparison Operators

```java
// Less than comparison
speedy.query("Product")
    .where(condition("salePrice", lt("$regularPrice")))
    .execute();

// Greater than or equal comparison
speedy.query("Product")
    .where(condition("currentStock", gte("$minimumStock")))
    .execute();

// Not equal comparison
speedy.query("User")
    .where(condition("createdBy", ne("$updatedBy")))
    .execute();
```

## Common Use Cases

### 1. Price Comparisons

**Find products on sale:**

```java
speedy.query("Product")
    .where(condition("salePrice", lt("$regularPrice")))
    .execute();
```

**Find products with significant discounts:**

```java
speedy.query("Product")
    .where(
        and(
            condition("salePrice", lt("$regularPrice")),
            condition("discountPercentage", gte(20))
        )
    )
    .execute();
```

### 2. Date Range Validation

**Find events with valid date ranges:**

```java
speedy.query("Event")
    .where(condition("startDate", lte("$endDate")))
    .execute();
```

**Find overlapping appointments:**

```java
speedy.query("Appointment")
    .where(
        or(
            condition("startTime", lt("$endTime")),
            condition("endTime", gt("$startTime"))
        )
    )
    .execute();
```

### 3. Inventory Management

**Find products with sufficient stock:**

```java
speedy.query("Product")
    .where(condition("currentStock", gte("$minimumStock")))
    .execute();
```

**Find products that need reordering:**

```java
speedy.query("Product")
    .where(
        and(
            condition("currentStock", lt("$minimumStock")),
            condition("active", eq(true))
        )
    )
    .execute();
```

### 4. User Activity Tracking

**Find self-updated records:**

```java
speedy.query("User")
    .where(condition("createdBy", eq("$updatedBy")))
    .execute();
```

**Find records updated by different users:**

```java
speedy.query("Document")
    .where(condition("createdBy", ne("$updatedBy")))
    .execute();
```

### 5. Financial Calculations

**Find transactions with matching amounts:**

```java
speedy.query("Transaction")
    .where(condition("debitAmount", eq("$creditAmount")))
    .execute();
```

**Find profitable orders:**

```java
speedy.query("Order")
    .where(condition("revenue", gt("$cost")))
    .execute();
```

## Complex Examples

### Product Inventory with Multiple Conditions

```java
speedy.query("Product")
    .where(
        and(
            // On sale
            condition("salePrice", lt("$regularPrice")),
            // Sufficient stock
            condition("currentStock", gte("$minimumStock")),
            // Active products
            condition("active", eq(true)),
            // In specific categories
            condition("category", in("electronics", "computers"))
        )
    )
    .select("id", "name", "salePrice", "regularPrice", "currentStock", "minimumStock")
    .orderByAsc("currentStock")
    .execute();
```

### Event Scheduling Validation

```java
speedy.query("Event")
    .where(
        and(
            // Valid date range
            condition("startDate", lte("$endDate")),
            // Future events
            condition("startDate", gte(LocalDate.now().toString())),
            // Active events
            condition("status", eq("active")),
            // Within budget
            condition("actualCost", lte("$budget"))
        )
    )
    .select("id", "title", "startDate", "endDate", "actualCost", "budget")
    .orderByAsc("startDate")
    .execute();
```

### User Activity Analysis

```java
speedy.query("User")
    .where(
        and(
            // Active users
            condition("active", eq(true)),
            // Recent activity
            condition("lastLoginDate", gte(LocalDate.now().minusDays(30).toString())),
            // Self-managed accounts
            condition("createdBy", eq("$updatedBy")),
            // Sufficient login count
            condition("loginCount", gte("$minimumLogins"))
        )
    )
    .select("id", "name", "lastLoginDate", "loginCount", "createdBy", "updatedBy")
    .orderByDesc("lastLoginDate")
    .execute();
```

## Field Reference Rules

### Syntax Rules

- **JSON API**: Use `$fieldName` to reference another field
- **Java Client**: Use `"$fieldName"` in `query(...)` conditions. In `get(...).key(...)` a value is always plain text
- **Field Names**: Must match exactly with entity field names
- **Case Sensitivity**: Field names are case-sensitive

### Validation Rules

- **Field Existence**: Referenced fields must exist in the entity
- **Type Compatibility**: Fields should be of compatible types for comparison
- **Error Handling**: A reference to an unknown field is rejected with `404` in a `$query` request and `400` in a GET
- **Authorization**: The caller must be allowed to read the referenced field unconditionally, just like the field it is
  compared with. Otherwise the request is rejected with `400`, because the comparison would reveal the hidden value. See
  [Request-Scoped Authorization](policy-authorization.md#enforcement-behavior)

### Sensitivity Control with `@SpeedySensitive`

The `@SpeedySensitive` annotation prevents fields from being used on the
right-hand side of `$` field references, protecting sensitive data from
exposure through query conditions.

**Only the referenced field (RHS) is blocked** — a sensitive field on the
left-hand side with a literal or a non-sensitive `$ref` on the right is
allowed.

#### Field-Level Sensitivity

```java
@Entity
public class User {
    // Blocked: ?otherField=$secretField → 400 Bad Request
    @SpeedySensitive
    private String secretField;

    // Allowed: ?secretField=$publicField → 200 OK
    private String publicField;
}
```

This blocks queries like:

```http
[GET] /speedy/v1/User?publicField=$secretField
```

But allows:

```http
[GET] /speedy/v1/User?secretField=literalValue
[GET] /speedy/v1/User?secretField=$publicField
```

#### Entity-Level Sensitivity (Cascade)

Applying `@SpeedySensitive` to the entity class makes **all fields
sensitive by default**. Individual fields can opt out with
`@SpeedySensitive(false)`:

```java
@SpeedySensitive
@Entity
public class SensitiveClassEntity {
    // Inherits sensitivity — blocked in $ references
    private String fieldA;

    // Overrides — allowed in $ references
    @SpeedySensitive(false)
    private String fieldB;
}
```

#### FK Traversal Sensitivity

Sensitivity is enforced through foreign-key traversals. Referencing a
sensitive field via a dot-notation path also fails:

```http
# Blocked — secretField on related entity is sensitive
POST /speedy/v1/SensitiveFkEntity/$query
{ "$where": { "name": "$sensitiveTestEntity.secretField" } }

# Allowed — publicField on related entity is not sensitive
POST /speedy/v1/SensitiveFkEntity/$query
{ "$where": { "name": "$sensitiveTestEntity.publicField" } }
```

#### Metadata Endpoint

The `/$metadata` endpoint exposes sensitivity at both entity and field
levels so clients can discover which fields accept `$` references:

```json
{
  "name": "SensitiveClassEntity",
  "sensitive": true,
  "fields": [
    { "outputProperty": "fieldA", "sensitive": true },
    { "outputProperty": "fieldB", "sensitive": false }
  ]
}
```

### Supported Operators

All comparison operators support field references:

| Operator              | JSON Example                    | Java Example     |
|-----------------------|---------------------------------|------------------|
| Equal                 | `"field1": "$field2"`           | `eq("$field2")`  |
| Not Equal             | `"field1": {"$ne": "$field2"}`  | `ne("$field2")`  |
| Less Than             | `"field1": {"$lt": "$field2"}`  | `lt("$field2")`  |
| Greater Than          | `"field1": {"$gt": "$field2"}`  | `gt("$field2")`  |
| Less Than or Equal    | `"field1": {"$lte": "$field2"}` | `lte("$field2")` |
| Greater Than or Equal | `"field1": {"$gte": "$field2"}` | `gte("$field2")` |

## Best Practices

### 1. Use Descriptive Field Names

```java
// Good: Clear field names
condition("salePrice", lt("$regularPrice"))

// Avoid: Unclear field names
condition("price1", lt("$price2"))
```

### 2. Combine with Other Conditions

```java
// Good: Combine field references with literal values
speedy.query("Product")
    .where(
        and(
            condition("salePrice", lt("$regularPrice")),
            condition("active", eq(true)),
            condition("category", in("electronics", "computers"))
        )
    )
    .execute();
```

### 3. Check Which Fields Exist

`/$metadata` lists the fields of every entity, and whether each may be referenced:

```java
JsonNode metadata = speedy.metadata();
```

### 4. Use for Data Validation

```java
// Validate data integrity
speedy.query("Order")
    .where(
        and(
            condition("startDate", lte("$endDate")),
            condition("totalAmount", gte("$subtotal"))
        )
    )
    .execute();
```

## Error Handling

### Common Errors

1. **Field Not Found**: `404` (`$query`) or `400` (GET) when referencing non-existent fields
2. **Type Mismatch**: Comparison errors when fields have incompatible types
3. **Invalid Syntax**: Parsing errors with malformed field references

### Debugging Tips

```java
// build() returns the request body without sending it
JsonNode body = speedy.query("Product")
    .where(condition("salePrice", lt("$regularPrice")))
    .build();
System.out.println(body.toPrettyString());
```

## Performance Considerations

- **Indexing**: Ensure referenced fields are properly indexed
- **Query Complexity**: Complex field reference queries may impact performance
- **Database Support**: Field references work with all supported databases

For more information about querying, see the [Query Operations](query-operation.md) and [SpeedyQuery](speedy-query.md)
documentation. 
# Speedy Query API

This document provides detailed information on how to use the Speedy Query API to query tables with different operators.

## Query Operations

A request body has these clauses: `$from`, `$where`, `$select`, `$expand`, `$orderBy` and `$page`. The `$` in front may
be left out. Anything else is rejected with `400`, so that a misspelled `$where` does not return every row.

### Query Resource by Field

**Request**

To query a user by name, use the following request:

```http
POST /speedy/v1/User/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "name": "John Doe"
    }
}
```

Alternatively, you can use the $eq operator:

```http
POST /speedy/v1/User/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "name": {
           "$eq": "John Doe" 
        }
    }
}
```

**Response**

```json
{
    "payload": [
        {
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            ...
        }
    ],
    "pageIndex": 0,
    "pageSize": 1,
    "totalCount": 1,
    "totalPages": 1
}
```

### Query Using Comparison Operators

A field's condition holds one operator. To apply several to the same field, combine them with `$and`; a condition with
more than one operator is rejected with `400`.

**Request**

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "cost": {
            "$and": [
                { "$gt": 50 },
                { "$lt": 200 }
            ]
        }
    }
}
```

**Response**

```json
{
    "payload": [
        {
            ...
        },
        {
            ...
        }
    ],
    "pageIndex": 0,
    "pageSize": 2,
    "totalCount": 2,
    "totalPages": 1
}
```

#### Supported Operators

| Operator | Symbol | Description            | Example                                  |
|----------|--------|------------------------|------------------------------------------|
| $eq      | =      | Equals                 | `{ "cost": { "$eq": 100 } }`             |
| $ne      | !=     | Not Equals             | `{ "cost": { "$ne": 100 } }`             |
| $lt      | <      | Less Than              | `{ "cost": { "$lt": 50 } }`              |
| $gt      | >      | Greater Than           | `{ "cost": { "$gt": 50 } }`              |
| $lte     | <=     | Less Than or Equals    | `{ "cost": { "$lte": 50 } }`             |
| $gte     | >=     | Greater Than or Equals | `{ "cost": { "$gte": 50 } }`             |
| $in      | <>     | In Array               | `{ "cost": { "$in": [50, 100, 150] } }`  |
| $nin     | <!>    | Not In Array           | `{ "cost": { "$nin": [50, 100, 150] } }` |
| $matches | =*     | Pattern Matching       | `{ "name": { "$matches": "*John*" } }`   |
| $between |        | Range, both ends included | `{ "cost": { "$between": [50, 100] } }` |
| $isnull  |        | Has no value           | `{ "deletedAt": { "$isnull": true } }`   |
| $isnotnull |      | Has a value            | `{ "deletedAt": { "$isnotnull": true } }` |

**Pattern Matching Syntax:**

- `*` = 0 or more characters/spaces
- `?` = exactly 1 character/space
- Every other character stands for itself, including `%`, `_` and `\`
- `$matches` works on text fields only
- Examples:
    - `"*John*"` matches "John", "Johnny", "John Doe", "My John", etc.
    - `"John*"` matches "John", "Johnny", "John Doe", etc.
    - `"*John"` matches "John", "My John", "The John", etc.

**Numbers and booleans:**

- Speedy never guesses a value. A text such as `"42"` or `"true"` is fine for a number or boolean field, but `"abc"`,
  1.5 for a whole-number field and `"yes"` for a boolean field are rejected with `400`. For booleans, 1 and 0 stand for
  true and false
- A number may be larger than the field can hold: `{ "$lt": 9999999999 }` finds every row that has a value
- `$in` and `$nin` take a list of values, not of objects or lists. `null` in such a list is skipped; use `$isnull`

### Query Using Field References

Speedy supports field-to-field comparisons using the `$` prefix. This allows you to compare values between different
fields in the same entity or related entities.

#### Basic Field Reference

**Request**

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

This query finds products where the sale price equals the regular price.

#### Field Reference with Operators

**Request**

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

This query finds products where the sale price is less than the regular price.

#### Complex Field Reference Examples

**Compare Date Fields**

```http
POST /speedy/v1/Order/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "startDate": {
            "$lte": "$endDate"
        }
    }
}
```

**Compare User Fields**

```http
POST /speedy/v1/User/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "createdBy": "$updatedBy"
    }
}
```

**Field Reference with Logical Operators**

```http
POST /speedy/v1/Product/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "$and": [
            { "salePrice": { "$lt": "$regularPrice" } },
            { "stockQuantity": { "$gt": "$minimumStock" } }
        ]
    }
}
```

#### Field Reference Rules

- **Prefix**: All field references must start with `$`
- **Field Names**: Use the exact field names as defined in your entity
- **Supported Operators**: `$eq`, `$ne`, `$lt`, `$gt`, `$lte` and `$gte`
- **Validation**: A reference to an unknown field is rejected with `404 Not Found`
- **Authorization**: The caller must be allowed to read the referenced field, just like the field it is compared with

#### Field Reference Examples

| Use Case         | Query                                             | Description           |
|------------------|---------------------------------------------------|-----------------------|
| Price Comparison | `{ "salePrice": { "$lt": "$regularPrice" } }`     | Find products on sale |
| Date Range       | `{ "startDate": { "$lte": "$endDate" } }`         | Valid date ranges     |
| User Tracking    | `{ "createdBy": "$updatedBy" }`                   | Self-updated records  |
| Inventory Check  | `{ "currentStock": { "$gte": "$minimumStock" } }` | Sufficient inventory  |

### Entity Expansion

Include related entities in your query results using the `$expand` parameter.

#### Simple Entity Expansion

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$expand": ["Product", "Procurement"]
}
```

#### Multi-Level Expansion

Use dot notation to expand nested relationships:

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$expand": [
        "Product",
        "Product.Category",
        "Product.Category.Supplier"
    ]
}
```

#### Complex Multi-Level Expansion

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$expand": [
        "Product",
        "Product.Category",
        "Product.Category.Supplier",
        "Procurement",
        "Procurement.Product",
        "Procurement.Product.Category"
    ]
}
```

#### Expansion with Other Query Parameters

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "quantity": { "$gt": 0 }
    },
    "$select": ["id", "quantity", "location", "product", "category", "supplier", "name"],
    "$expand": [
        "Product",
        "Product.Category",
        "Product.Category.Supplier"
    ],
    "$orderBy": {
        "quantity": "DESC"
    },
    "$page": {
        "$index": 0,
        "$size": 10
    }
}
```

#### Multi-Level Expansion Rules

- **Dot Notation**: Use dots (`.`) to separate entity levels in the expansion path
- **Path Matching**: Segments are entity names and are matched case-insensitively. A path that matches no association is
  ignored
- **To-one only**: Only `@ManyToOne` and `@OneToOne` associations can be expanded
- **Backward Compatibility**: Simple entity names (e.g., `"Product"`) still work
- **Performance**: Each expanded association costs one additional query for the whole page, not one per row
- **Validation**: A path with an empty segment (`Product..Category`) is rejected with `400`

#### Multi-Level Expansion Examples

| Use Case              | Expansion                                     | Description                      |
|-----------------------|-----------------------------------------------|----------------------------------|
| Product with Category | `["Product", "Product.Category"]`             | Include product and its category |
| Deep Supplier Chain   | `["Product", "Product.Category", "Product.Category.Supplier"]` | Include complete supplier chain |
| Multiple Paths        | `["Product", "Product.Category", "Procurement"]` | Different expansion paths     |

List every level: `Product.Category` on its own does not expand `Product`, so there is nothing to expand it in.

### Select Fields

Limit the response to specific fields using the `$select` parameter. Together with `$expand`, it goes by field name on
every level: list the association and the fields wanted from the expanded entity, e.g.
`"$select": ["id", "quantity", "product", "name"]` with `"$expand": ["Product"]`. If the list has no field of the
expanded entity, only its key is returned.

**Usage without `$expand`:**

```http
POST /speedy/v1/User/$query
Accept: application/json;charset=UTF-8
Content-Type: application/json;charset=UTF-8

{
    "$from": "User",
    "$select": ["id", "name", "email", "type"],
    "$where": {
        "active": true
    }
}
```

**Response**

```json
{
    "payload": [
        {
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "email": "john.doe@example.com",
            "type": "ADMIN"
        }
    ],
    "pageIndex": 0,
    "pageSize": 1,
    "totalCount": 1,
    "totalPages": 1
}
```

Only the fields listed in `$select` are included in the response payload. All other entity fields are omitted.

**Performance note:** When `$select` is specified, the database query fetches only the requested columns (plus primary
keys and required foreign keys) rather than `SELECT *`. This reduces database I/O, network transfer, and memory usage,
especially for entities with many columns or large text/blob fields.

**Count queries with `$select`:**

Set `$select` to an array containing the string `"$count"` to execute a lightweight `COUNT(*)` query:

```http
POST /speedy/v1/User/$query
Accept: application/json;charset=UTF-8
Content-Type: application/json;charset=UTF-8

{
    "$from": "User",
    "$select": ["$count"],
    "$where": {
        "active": true
    }
}
```

**Response**

```json
{
    "count": 42
}
```

### Query Using Logical Operator - AND and OR

Combine multiple conditions using logical operators.

**And Request**

```http
POST /speedy/v1/User/$query  
Accept: application/json  
Content-Type: application/json  

{
    "$where": {
        "$and": [
            { "id": "1" },
            { "desc": "desc1" }
        ]
    }
}
```

**OR Request**

```http
POST /speedy/v1/User/$query  
Accept: application/json  
Content-Type: application/json  

{
    "$where": {
        "$or": [
            { "id": "1" },
            { "desc": "desc1" }
        ]
    }
}
```

**AND-OR Request**

```http
POST /speedy/v1/User/$query  
Accept: application/json  
Content-Type: application/json  

{
    "$where": {
        "$or": [
            { "$and": [
                { "id": "1" },
                { "desc": "desc1" }
            ] },
            { "$and": [
                { "id": "2" },
                { "desc": "desc2" }
            ] }
        ]
    }
}
```

#### Logical Operators

| Operator | Description                        | Example                                                 |
|----------|------------------------------------|---------------------------------------------------------|
| $and     | Logical AND (All conditions match) | `{ "$and": [{ "role": "admin" }, { "active": true }] }` |
| $or      | Logical OR (Any condition matches) | `{ "$or": [{ "role": "admin" }, { "role": "user" }] }`  |

`$or` needs at least one condition. An empty one, as in `{ "$or": [] }`, is refused with `400`.

#### Field-Level Logical Operators

`$or`/`$and` can also be nested inside a single field's predicate, so only that field
needs repeating instead of the whole condition object — useful for patterns like "field
matches a value OR is null":

```http
POST /speedy/v1/User/$query  
Accept: application/json  
Content-Type: application/json  

{
    "$where": {
        "desc": {
            "$or": [
                { "$eq": null },
                { "$eq": "desc1" }
            ]
        },
        "active": true
    }
}
```

As with the top-level form, `$or`/`$and` must be the only key inside the field's
predicate object — combine additional operators as further entries in the array instead
of mixing a logical key with a plain operator key.

### Paging Query

Control the size of the response using paging. `$index` starts at 0:

**Request**

```http
POST /speedy/v1/User/$query
Accept: application/json
Content-Type: application/json

{
    "$page": {
        "$index": 0,
        "$size": 2
    }
}
```

**Response**

```json
{
    "payload": [
        {
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            ...
        }
    ],
    "pageIndex": 0,
    "pageSize": 2,
    "totalCount": 2,
    "totalPages": 1
}
```

#### Page Size Limits

The server enforces a configurable maximum page size:

- **No `$page` specified** — the server uses its configured `defaultPageSize`, clamped to `maxPageSize`.
- **`$page.$size` exceeds `maxPageSize`** — the server responds with **400 Bad Request**.

```json
{
    "status": 400,
    "message": "Requested page size 5000 exceeds maximum allowed page size 1000",
    "timestamp": "..."
}
```

Configure the limits via `ISpeedyConfiguration.getMaxPageSize()` and `ISpeedyConfiguration.getDefaultPageSize()`. A
negative `$index` is rejected with `400`. See [Request Limits](getting-started.md#request-limits) for the other limits.

### Order By Query

Sort the results using the `$orderBy` parameter. Fields are applied in the order given:

**Request**

```http
POST /speedy/v1/User/$query
Accept: application/json
Content-Type: application/json

{
    "$orderBy": {
        "type": "ASC",
        "createdAt": "DESC"
    }
}
```

**Response**

```json
{
    "payload": [
        {
            ...
        },
        {
            ...
        }
    ],
    "pageIndex": 0,
    "pageSize": 2,
    "totalCount": 2,
    "totalPages": 1
}
```
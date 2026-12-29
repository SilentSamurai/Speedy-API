# Speedy Get API

create entity CRUD apis without writing a line of code

### Get Operations

#### Get all resource

retrieve all resource in a single resource type / entity

**URL**

```http
[GET] /speedy/v1/User
```

**Response**

```json
{
    "payload": [
        {
            "lastLoginDate": null,
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            "loginCount": 0,
            "type": "ADMIN",
            "phoneNo": "9876543210",
            "createdAt": "2024-02-28T12:00:00",
            "deletedAt": null
        },
        {
            "lastLoginDate": null,
            "id": "2b3c4d5e-6789-01ab-cdef-2345678901bc",
            "name": "Jane Smith",
            "updatedAt": "2024-02-28T16:30:00",
            "email": "jane.smith@example.com",
            "loginCount": 0,
            "type": "USER",
            "phoneNo": "8765432109",
            "createdAt": "2024-02-28T13:15:00",
            "deletedAt": null
        },
        ...
    ],
    "pageIndex": 0,
    "pageSize": 2,
    "totalCount": 2,
    "totalPages": 1
}
```

<hr>

#### Filter via Key Field

retrieve a single resource with primary key. The key is a filter, not a part of the path: `/speedy/v1/User/1a2b` is
answered with 400.

**URL**

```http
[GET] /speedy/v1/User?id=1a2b3c4d-5678-90ab-cdef-1234567890ab
```

**Response**

```json
{
    "payload": [
        {
            "lastLoginDate": null,
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            "loginCount": 0,
            "type": "ADMIN",
            "phoneNo": "9876543210",
            "createdAt": "2024-02-28T12:00:00",
            "deletedAt": null
        }
    ],
    "pageSize": 1,
    "pageIndex": 0,
    "totalCount": 1,
    "totalPages": 1
}
```

**A key that matches nothing**

A GET always reads a *collection*, even when the filter is the full primary key. There is no
single-resource address on this path — the key becomes a filter, and the response is the same paged
envelope as any other read. So a key that matches no row is an empty payload with `200 OK`, not a
`404`:

```json
{
    "payload": [],
    "pageSize": 0,
    "pageIndex": 0,
    "totalCount": 0,
    "totalPages": 0
}
```

`$update` and `$delete` differ, and deliberately: those address one specific row, so a
well-formed key that matches nothing is `404 Not Found` (and an *incomplete* composite key is
`400 Bad Request`). See [Update](put-operation.md) and [Delete](delete-operation.md).

<hr>

#### Writing Filter Values

| You want to filter by           | Write                                   |
|---------------------------------|-----------------------------------------|
| a simple value                  | `name=John`                             |
| text with spaces                | `name='John Doe'` or `name=John%20Doe`  |
| text with `&`, `=`, `+`, `%`, `#` | percent-encode it: `name=R%26D`       |
| text starting with `$`          | quote it: `name='$cost'`                |
| the value of another field      | `salePrice=$regularPrice`, see [Field References](field-references.md) |
| a timestamp with an offset      | `at=2025-03-04T05:06:07%2B05:30`        |

- One pair of single or double quotes around a value is optional and is removed. Everything inside it is the value,
  including spaces and further quotes.
- A number or boolean field needs such a value: `active=yes` is rejected with `400`. `1` and `0` stand for true and
  false.
- Encode names and values, but not the `=` and `&` between them.
- The spaces around `?`, `=` and `&` in the examples below are only there for readability.
- Names that start with `$` are reserved: `$select`, `$expand`, `$orderBy`, `$orderByAsc`, `$orderByDesc`, `$pageNo`,
  `$pageSize` and `$format`. Any other name with a `$` and a filter on an unknown field are rejected with `400`.
- Filters are combined with AND, and each compares for equality. A field can be given once. For ranges, `$or`, `$in` and
  patterns use [QUERY Operations](query-operation.md).
- A field of a related entity is reached with a dot: `category.name='Electronics'`.

<hr>

#### Filter via Non Key Field

retrieve multiple resource with filter with resource fields

**URL**

```http
[GET] /speedy/v1/User ? type = "ADMIN"
```

get all admin users

**Response**

```json
{
    "payload": [
        {
            "lastLoginDate": null,
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            "loginCount": 0,
            "type": "ADMIN",
            "phoneNo": "9876543210",
            "createdAt": "2024-02-28T12:00:00",
            "deletedAt": null
        }
    ],
    "pageSize": 1,
    "pageIndex": 0,
    "totalCount": 1,
    "totalPages": 1
}
```

<hr>

#### Filter with Multiple Fields

retrieve multiple resource with filter with resource fields

**URL**

```http
[GET] /speedy/v1/User ? type = "ADMIN" & name = "John Doe"
```

get all admin user with name John Doe

**Response**

```json
{
    "payload": [
        {
            "lastLoginDate": null,
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab",
            "name": "John Doe",
            "updatedAt": "2024-02-28T15:00:00",
            "email": "john.doe@example.com",
            "loginCount": 0,
            "type": "ADMIN",
            "phoneNo": "9876543210",
            "createdAt": "2024-02-28T12:00:00",
            "deletedAt": null
        }
    ],
    "pageSize": 1,
    "pageIndex": 0,
    "totalCount": 1,
    "totalPages": 1
}
```

<hr>

#### Paged Request

the paging the request

**URL**

```http
[GET] /speedy/v1/User ? $pageSize = 100 & $pageNo = 0
```

```http
[GET] /speedy/v1/User ? $pageSize = 10 & $pageNo = 2
```

`$pageNo` starts at 0; a negative number is rejected with `400`.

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
    "pageSize": 2,
    "pageIndex": 2,
    "totalCount": 22,
    "totalPages": 3
}
```

`pageSize` in the response is the number of rows returned, which can be smaller than the size asked for.
`totalCount` and `totalPages` describe the whole result.

#### Ordered Request

order the request with different columns

```http
[GET] /speedy/v1/User ? $orderByAsc = 'type' & $orderByDesc = 'createdAt'
```

`$orderBy` is a shorter name for `$orderByAsc`. Both, and `$orderByDesc`, take several fields separated by commas.
Ascending fields are applied before descending ones, whatever their order in the URL.

**Response**

```json
{
    "payload": [
        // ordered request
        {
            ...
        },
        {
            ...
        }
    ],
    "pageSize": 2,
    "pageIndex": 0
}
```

<hr>

#### Entity Expansion

include related entities in your results using the `$expand` parameter. Paths can be given as separate `$expand`
parameters or in one, separated by commas: `$expand=Product,Product.Category`

**Simple Expansion**

```http
[GET] /speedy/v1/Inventory ? $expand = 'Product'
```

**Multi-Level Expansion**

```http
[GET] /speedy/v1/Inventory ? $expand = 'Product' & $expand = 'Product.Category'
```

**Complex Multi-Level Expansion**

```http
[GET] /speedy/v1/Inventory ? $expand = 'Product' & $expand = 'Product.Category' & $expand = 'Product.Category.Supplier' & $expand = 'Procurement' & $expand = 'Procurement.Product'
```

**Response with Expanded Entities**

```json
{
    "payload": [
        {
            "id": "inventory-1",
            "quantity": 100,
            "location": "Warehouse A",
            "product": {
                "id": "product-1",
                "name": "Laptop",
                "price": 999.99,
                "category": {
                    "id": "category-1",
                    "name": "Electronics",
                    "supplier": {
                        "id": "supplier-1",
                        "name": "TechCorp"
                    }
                }
            },
            "procurement": {
                "id": "procurement-1",
                "amount": 50000,
                "product": {
                    "id": "product-1",
                    "name": "Laptop"
                }
            }
        }
    ],
    "pageSize": 1,
    "pageIndex": 0,
    "totalCount": 1,
    "totalPages": 1
}
```

For detailed information about multi-level expansions, see [Multi-Level Expansions](multi-level-expansions.md).

<hr>

#### Select Fields

Limit the response to specific fields using the `$select` parameter.

```http
[GET] /speedy/v1/User ? $select=id,name,email,type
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

**Combining `$select` with `$expand`:**

```http
[GET] /speedy/v1/Inventory ? $select=id,quantity,product,name & $expand=Product
```

`$select` goes by field name on every level, so it has to list the association itself (`product`) and the fields wanted
from the expanded entity (`name`). Leaving out `product` drops it from the response even though it was expanded, and
leaving out `name` returns only its key.

<hr>

#### Count Queries

Return only the entity count without loading records using `$select=$count`.

```http
[GET] /speedy/v1/User ? $select=$count
```

**Response**

```json
{
    "count": 42
}
```

This executes a lightweight `COUNT(*)` query without fetching or serializing any entity data.

<hr>

#### Page Size Limits

GET requests respect configurable page size limits:

- **No `$pageSize` specified** — the server uses its configured `defaultPageSize`, clamped to `maxPageSize`.
- **`$pageSize` specified** — the value must not exceed `maxPageSize`. If it does, the server responds with **400 Bad
  Request**.

```http
GET /speedy/v1/User ? $pageSize=5000
```

```json
{
    "status": 400,
    "message": "Requested page size 5000 exceeds maximum allowed page size 1000",
    "timestamp": "2026-05-29T12:00:00Z"
}
```

Configure the limits by overriding `ISpeedyConfiguration.getMaxPageSize()` and
`ISpeedyConfiguration.getDefaultPageSize()`. See [Request Limits](getting-started.md#request-limits) for these and the
other limits.

<hr>

#### HEAD

A HEAD request is answered with the status and headers of the same GET, without the body.

<hr>

#### ETag / `If-None-Match`

A GET that resolves to a single row on an entity with a `@SpeedyETag` field carries an `ETag`
response header; a matching `If-None-Match` returns `304 Not Modified`. See
[Conditional Requests / ETags](conditional-requests.md) for the opt-in and full behavior.
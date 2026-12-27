# Speedy Delete API

create entity CRUD apis without writing a line of code

### Delete Operations

#### Bulk Delete

delete one or more resources by primary key. More than one key in a request needs
[`@SpeedyBulk`](put-operation.md#allowing-bulk-requests-with-speedybulk) on the entity. A bulk delete is all-or-nothing:
if one key does not exist, the response is `404` and nothing is deleted.

**URL**

```http
[DELETE] /speedy/v1/User/$delete
```

**Request Body**

```json
[
    {
        "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab"
    },
    {
        "id": "2b3c4d5e-6789-01ab-cdef-2345678901bc"
    }
]
```

**Response**

```json
{
    "payload": [
        {
            "id": "1a2b3c4d-5678-90ab-cdef-1234567890ab"
        },
        {
            "id": "2b3c4d5e-6789-01ab-cdef-2345678901bc"
        }
    ],
    "pageIndex": 0,
    "pageSize": 2
}
```

<hr>

#### Optimistic concurrency — `If-Match`

A single-key DELETE on an entity with a `@SpeedyETag` field honors `If-Match`: a stale tag (or a
missing row) returns `412 Precondition Failed` instead of deleting the row. See
[Conditional Requests / ETags](conditional-requests.md) for details.

<hr>
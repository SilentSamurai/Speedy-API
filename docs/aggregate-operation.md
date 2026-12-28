# Aggregate Operations (Group By)

`$aggregate` calculates numbers over groups of rows: revenue per month, orders per status, the average price per
category. The database does the work, so a chart needs one request and no rows.

**Request:** the revenue and the number of orders per status and month, where the revenue is above 1000

```http
POST /speedy/v1/Order/$aggregate
Accept: application/json
Content-Type: application/json

{
    "$where": { "createdAt": { "$gte": "2026-01-01T00:00:00" } },
    "$groupBy": [
        { "field": "status" },
        { "field": "createdAt", "unit": "month" }
    ],
    "$aggregate": {
        "revenue": { "function": "sum", "field": "amount" },
        "orders": { "function": "count" }
    },
    "$having": { "revenue": { "$gt": 1000 } },
    "$orderBy": { "createdAt": "asc" },
    "$page": { "$index": 0, "$size": 100 }
}
```

**Response**

```json
{
    "payload": [
        {
            "group": { "status": "PAID", "createdAt": "2026-01-01T00:00:00" },
            "totals": { "revenue": 1250.5, "orders": 14 }
        },
        {
            "group": { "status": "PAID", "createdAt": "2026-02-01T00:00:00" },
            "totals": { "revenue": 2980, "orders": 31 }
        }
    ],
    "pageIndex": 0,
    "pageSize": 2,
    "totalCount": 2,
    "totalPages": 1
}
```

`group` has the fields that were grouped by, `totals` the numbers under the names chosen in the request, and `totalCount`
is the number of groups.

| Clause       | Meaning                                                                                             |
|--------------|-----------------------------------------------------------------------------------------------------|
| `$where`     | Which rows to look at. The same as in [`$query`](query-operation.md)                                 |
| `$groupBy`   | Up to 5 fields. Without it, all rows form one group and `group` is empty                             |
| `$aggregate` | Required. Up to 10 numbers, each under a name of letters, digits and underscores                     |
| `$having`    | Which groups to return                                                                              |
| `$orderBy`   | Fields in `$groupBy` or names in `$aggregate`, each `asc` or `desc`                                  |
| `$page`      | The same as in `$query`                                                                             |

The `$` in front of a clause may be left out. A `null` counts as not sent, and an unknown clause is rejected with `400`.

> **Set `$size` for charts.** Without it a page has the default size (20), so a chart of 31 days would miss 11 of them.
> There are more groups than on the page if `totalCount` is larger than the number of entries in `payload`.

## Groups

There is one group for every combination of values that occurs in the rows:

- A combination without rows is missing. A chart has to fill in the zero itself.
- Rows without a value in a field form a group of their own, with `null`.
- The groups come in a fixed order, so no group is missing or repeated across pages.
- Whether `Paid` and `paid` are the same value depends on the database, just as in a filter. In MySQL they usually are.

A field of a linked entity works like in a filter, one level deep:

| `$groupBy`                       | `group`                                    |
|----------------------------------|--------------------------------------------|
| `{ "field": "category.name" }`   | `{ "category": { "name": "Food" } }`       |
| `{ "field": "category" }`        | `{ "category": { "id": "c-1" } }`          |

Group by `category` and `category.name` together if two categories may have the same name.

### Dates

With a `unit`, a date is grouped by the period it lies in, and `group` has the first moment of that period:

| `unit`    | `2026-08-16T13:45:10` becomes |                                      |
|-----------|-------------------------------|--------------------------------------|
| `hour`    | `2026-08-16T13:00:00`         | Not for a date without a time        |
| `day`     | `2026-08-16T00:00:00`         |                                      |
| `week`    | `2026-08-10T00:00:00`         | A week starts on Monday              |
| `month`   | `2026-08-01T00:00:00`         |                                      |
| `quarter` | `2026-07-01T00:00:00`         |                                      |
| `year`    | `2026-01-01T00:00:00`         |                                      |

Without a `unit`, every different moment is a group.

A date with a time zone (`Instant`, `ZonedDateTime`) is cut in UTC, whatever the time zone of the server or the database
is. A date without one (`LocalDateTime`, `LocalDate`) is cut as it is stored.

A field can be in `$groupBy` only once. Year and month together are not needed: a month already includes its year.

## Numbers

| `function`      | Result                                                                       | `field`                    |
|-----------------|------------------------------------------------------------------------------|----------------------------|
| `count`         | The rows of the group; with a field, the rows that have a value in it         | Optional, any field        |
| `countDistinct` | How many different values the field has, not counting empty ones              | Any field                  |
| `sum`           | The sum                                                                      | A number                   |
| `avg`           | The average                                                                  | A number                   |
| `min`, `max`    | The smallest and the largest value                                           | A number                   |

- Empty values are ignored. If there is nothing to calculate with, the result is `null`, and `0` for the counts.
- Sums of integer and decimal columns are exact. Sums of floating-point columns (`Double`, `Float`) and all averages have
  up to 15 digits. SQLite has no decimal type, so there this applies to decimal columns too.
- Totals of groups cannot be derived from averages: the average of two averages is not the average of all rows. Send a
  second request with fewer fields in `$groupBy` instead.

## Conditions on groups

`$where` decides which rows are looked at, `$having` which groups are returned. `$having` compares the names in
`$aggregate` to fixed numbers with `$eq`, `$ne`, `$lt`, `$lte`, `$gt` and `$gte`, and combines conditions like `$where`:

```json
{
    "$having": {
        "$or": [
            { "revenue": { "$gt": 1000 } },
            { "orders": { "$gte": 10 } }
        ]
    }
}
```

Avoid `$eq` with sums of floating-point columns and with averages: they are compared before they are rounded.

## Authorization

A number tells something about the rows it was made from, so the [policy](policy-authorization.md) is applied before the
query runs:

- The caller gets numbers about the rows they may see. A conditional `ALLOW` such as "only my own orders" limits
  `$aggregate` just as it limits a list.
- Every field in `$groupBy`, `$aggregate` and `$where` must be readable on all of those rows. Otherwise the request is
  rejected with `400`; no field is left out silently.
- A conditional `DENY` on the whole entity shows some rows with their key only. For such a caller only the key can be used,
  and `count` without a field.
- A field of a linked entity must be readable there on every row, and so must the link itself.
- `@SpeedySensitive` fields and fields that are never part of a response cannot be used at all.

## Java client

```java
import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;

SpeedyAggregateResult result = speedy.aggregate("Order")
        .where(condition("createdAt", gte("2026-01-01T00:00:00")))
        .groupBy("status")
        .groupBy("createdAt", DateUnit.MONTH)
        .sum("revenue", "amount")
        .count("orders")
        .having(condition("revenue", gt(1000)))
        .orderByAsc("createdAt")
        .pageSize(100)
        .execute();

for (SpeedyAggregateResult.Row row : result.rows()) {
    String status = row.group("status").asText();       // or row.group(Order.class).getStatus()
    BigDecimal revenue = row.total("revenue");
}
```

Several conditions, also from several calls of `where` or `having`, must all hold.

## Generated clients

The [OpenAPI document](api-docs.md) has an operation `Aggregate{Entity}` per entity. All of them share the type
`AggregateRequest`. The response has rows of the type `{Entity}AggregateRow`, where `group` is the entity itself with only
the grouped fields set, and `totals` a map from name to number.

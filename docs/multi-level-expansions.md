# Multi-Level Expansions

Speedy API supports multi-level entity expansions using dot notation, allowing you to include deeply nested related
entities in your query results.

## Overview

Multi-level expansions enable you to traverse to-one relationships (`@ManyToOne`, `@OneToOne`) and include data from
related entities at any depth. To-many relationships cannot be expanded; query the other side instead.
This is particularly useful for complex data models where entities have multiple levels of relationships.

## Basic Syntax

Use dot notation (`.`) to separate entity levels in the expansion path:

```
RelatedEntity.NestedEntity
```

The path starts at the queried entity, uses **entity names** rather than field names, and ignores case. List every level
you want: `Product.Category` expands the category inside a product, so `Product` has to be listed as well.

## Examples

### Simple Multi-Level Expansion

```java
// Expand product and its category
speedy.query("Inventory")
    .expand("Product")
    .expand("Product.Category")
    .execute();
```

### Deep Nested Expansion

```java
// Expand complete supplier chain
speedy.query("Inventory")
    .expand("Product")
    .expand("Product.Category")
    .expand("Product.Category.Supplier")
    .expand("Product.Category.Supplier.Address")
    .execute();
```

### Multiple Expansion Paths

```java
// Different expansion paths from the same root entity
speedy.query("Inventory")
    .expand("Product")
    .expand("Product.Category")
    .expand("Procurement")
    .expand("Procurement.Product")
    .expand("Procurement.Product.Category")
    .execute();
```

## HTTP API Examples

### Basic Multi-Level Expansion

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

### Complex Multi-Level Expansion

```http
POST /speedy/v1/Inventory/$query
Accept: application/json
Content-Type: application/json

{
    "$where": {
        "quantity": { "$gt": 0 }
    },
    "$select": ["id", "quantity", "location", "product", "category", "supplier", "procurement", "name"],
    "$expand": [
        "Product",
        "Product.Category",
        "Product.Category.Supplier",
        "Procurement",
        "Procurement.Product",
        "Procurement.Product.Category"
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

`$select` goes by field name on every level. It has to list the associations to keep (`product`, `category`, ...) as
well as the fields wanted from the expanded entities (`name`). Without `$select`, everything is returned.

## Response Structure

When using multi-level expansions, the response will include nested objects representing the expanded entities:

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
                        "name": "TechCorp",
                        "address": {
                            "id": "address-1",
                            "street": "123 Tech Street",
                            "city": "Tech City"
                        }
                    }
                }
            },
            "procurement": {
                "id": "procurement-1",
                "amount": 50000,
                "product": {
                    "id": "product-1",
                    "name": "Laptop",
                    "category": {
                        "id": "category-1",
                        "name": "Electronics"
                    }
                }
            }
        }
    ],
    "pageIndex": 0,
    "pageSize": 10
}
```

## Rules and Best Practices

### Expansion Rules

- **Dot Notation**: Use dots (`.`) to separate entity levels
- **To-one only**: To-many associations are not expanded
- **Case**: Entity names are matched case-insensitively
- **Unknown paths**: A path that matches no association is ignored, not rejected
- **Validation**: A path with an empty segment (`Product..Category`) is rejected with `400`, and so is a request with more
  than `getMaxExpandCount()` entries (10 by default)

### Performance Considerations

- **Queries**: Each expanded association is fetched with one additional query for the whole page, not one per row and not
  with a join
- **Data Volume**: Multi-level expansions can significantly increase response size
- **Memory Usage**: Large nested objects consume more memory

### Best Practices

1. **Selective Expansion**: Only expand the paths you need
2. **Field Selection**: Use `$select` to limit returned fields
3. **Pagination**: Always use pagination for large datasets
4. **Testing**: Test expansion paths with your specific data model
5. **Monitoring**: Monitor query performance with complex expansions

## Common Use Cases

### E-commerce Inventory

```java
// Get inventory with complete product information
speedy.query("Inventory")
    .expand("Product")
    .expand("Product.Category")
    .expand("Product.Category.Supplier")
    .expand("Product.Category.Supplier.Address")
    .where(condition("quantity", gt(0)))
    .execute();
```

### Order Management

An order's items are a to-many relationship, so start from the item:

```java
// Get order items with their order, customer and product
speedy.query("OrderItem")
    .expand("Order")
    .expand("Order.Customer")
    .expand("Product")
    .expand("Product.Category")
    .where(condition("order.status", eq("pending")))
    .execute();
```

### User Management

```java
// Get users with complete profile information
speedy.query("User")
    .expand("Profile")
    .expand("Profile.Address")
    .expand("Department")
    .expand("Department.Manager")
    .where(condition("active", eq(true)))
    .execute();
```

## Error Handling

An empty path segment:

```json
{
    "status": 400,
    "message": "Invalid expansion path: Category..Product - empty segment",
    "timestamp": "2026-05-28T13:45:00"
}
```

Too many entries:

```json
{
    "status": 400,
    "message": "too many $expand entries: 11 (max 10)",
    "timestamp": "2026-05-28T13:45:00"
}
```

A path that names no association of the entity is not an error. If an expected object comes back with only its key, check
the entity names in the path, that every level is listed, and that `$select` does not leave the fields out.

## Related Documentation

- [Query Operations](query-operation.md) - General query operations
- [SpeedyQuery](speedy-query.md) - Java client query builder
- [Field References](field-references.md) - Field-to-field comparisons
- [Getting Started](getting-started.md) - Basic setup and configuration 
# Speedy Java Client

A library-agnostic Java client for Speedy API. Zero framework dependency on the default classpath — bring your own HTTP
transport.

## Quick Start

### Production (JDK HttpClient, zero deps)

```java
Speedy speedy = Speedy.connect("http://localhost:8080");

List<User> users = speedy.get("User")
        .execute()
        .list(User.class);
```

### Spring RestTemplate (optional)

```java
Speedy speedy = Speedy.builder()
        .baseUrl("http://localhost:8080")
        .transport(new RestTemplateTransport())
        .build();

User user = speedy.get("User")
        .key("id", 123)
        .execute()
        .first(User.class);
```

`new RestTemplateTransport()` creates its own `RestTemplate`. To use yours, pass it in, for example with timeouts or
interceptors. It must be able to send `PATCH`, which the `HttpURLConnection` behind a plain `new RestTemplate()` cannot:
create it with `new RestTemplate(new JdkClientHttpRequestFactory())`.

### MockMvc Integration Testing

```java
SpeedyTest speedy = SpeedyTest.mockMvc(mockMvc);

speedy.get("User")
    .key("id", 123)
    .execute()
    .expectOk()
    .expectJsonPath("$.payload[*].name", everyItem(notNullValue()));
```

## CRUD Operations

```java
import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;

// Create
SpeedyResult created = speedy.create("User")
    .field("name", "John")
    .field("email", "john@example.com")
    .execute();
User user = created.first(User.class);

// Read by PK
User user = speedy.get("User")
    .key("id", 123)
    .execute()
    .first(User.class);

// Update (PATCH — only the given fields)
speedy.update("User")
    .key("id", 123)
    .field("name", "Jane")
    .execute();

// Replace (PUT — omitted nullable fields are cleared)
speedy.replace("User")
    .key("id", 123)
    .field("name", "Jane")
    .field("email", "jane@example.com")
    .execute();

// Delete
speedy.delete("User")
    .key("id", 123)
    .execute();
```

## Key Values

A value passed to `key(...)` is always taken literally and is encoded for the URL, so it can contain spaces, `&`, quotes
or any other character. Text starting with `$` is not a field reference here; use `query(...)` to compare two fields.
Dot notation reaches a related entity: `.key("category.id", categoryId)`.

## Query Building

```java
import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;

List<User> users = speedy.query("User")
    .where(
        and(
            condition("active", eq(true)),
            condition("age", gte(18))
        )
    )
    .orderByAsc("name")
    .pageSize(20)
    .pageNo(0)
    .expand("profile")
    .select("id", "name", "email")
    .execute()
    .list(User.class);

// Count
long total = speedy.query("User")
    .where(condition("active", eq(true)))
    .count();
```

## Typed Responses

`SpeedyResult` provides typed deserialization:

```java
SpeedyResult result = speedy.get("User").execute();

List<User> users = result.list(User.class);
User first = result.first(User.class);
Optional<User> opt = result.firstOptional(User.class);
JsonNode raw = result.raw();
JsonNode firstRaw = result.firstRaw();
int page = result.pageIndex();
int size = result.pageSize();
boolean empty = result.isEmpty();
```

## Error Handling

All errors surface as unchecked `SpeedyException` subclasses:

```java
try {
    speedy.create("User").field("name", null).execute();
} catch (SpeedyBadRequestException e) {
    e.statusCode();      // 400
    e.serverMessage();   // validation error detail
}
```

| Exception                        | HTTP Status        |
|----------------------------------|--------------------|
| `SpeedyBadRequestException`      | 400                |
| `SpeedyNotFoundException`        | 404                |
| `SpeedyServerException`          | 500+               |
| `SpeedyConnectionException`      | network failure    |
| `SpeedyDeserializationException` | JSON parse failure |
| `SpeedyException`                | any other, e.g. 403 or 412 |

## Custom Transport

Implement `SpeedyTransport` for any HTTP library:

```java
Speedy speedy = Speedy.builder()
    .baseUrl("http://localhost:8080")
    .transport(request -> {
        // Your custom HTTP logic
        return new SpeedyRawResponse(200, Map.of(), "{\"payload\":[]}");
    })
    .build();
```

The URL in `request.url()` is complete and already percent-encoded. Send it as it is: if your HTTP library accepts URL
*templates* as strings (as `RestTemplate` and `WebClient` do), pass `URI.create(request.url())` instead, or it is encoded
twice. Return 4xx and 5xx responses rather than throwing, so that the client can turn them into its own exceptions.

## Interceptors

Chain interceptors for auth headers, logging, tracing:

```java
Speedy speedy = Speedy.builder()
        .baseUrl("http://localhost:8080")
        .interceptor(req -> req.withHeader("Authorization", "Bearer token"))
        .interceptor(req -> req.withHeader("X-Trace-Id", UUID.randomUUID().toString()))
        .build();
```

## Query Operators

| Operator    | Method            |
|-------------|-------------------|
| `$eq`       | `eq(value)`       |
| `$ne`       | `ne(value)`       |
| `$gt`       | `gt(value)`       |
| `$lt`       | `lt(value)`       |
| `$gte`      | `gte(value)`      |
| `$lte`      | `lte(value)`      |
| `$in`       | `in(values...)`   |
| `$nin`      | `nin(values...)`  |
| `$matches`  | `matches(pattern)`, `contains(text)` |
| `$between`  | `between(low, high)` |
| `$isnull`   | `isnull()`        |
| `$isnotnull`| `isnotnull()`     |

Logical: `and(conditions...)`, `or(conditions...)`

## Dependencies

- **Required**: Jackson (`jackson-databind`, `jackson-datatype-jsr310`)
- **Optional**: Spring Web (`RestTemplateTransport`), Spring Test (`MockMvcTransport`), Hamcrest + json-path (
  `SpeedyTestResult` assertions)
- **Also required**: `speedy-commons`, which has no Spring dependency
- **No** Spring on the default classpath

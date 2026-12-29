# Speedy-API

**Instant REST CRUD APIs for all your JPA entities — without writing a single line of controller code.**

Speedy-API is a Spring Boot library that exposes every `@Entity` in your application as a fully-featured REST resource. Annotate your entities, drop in a small configuration class, and Speedy gives you list, query, create, update, delete, metadata, paging, ordering, field selection, and relationship expansion out of the box — all backed by jOOQ-generated SQL.

![release workflow](https://github.com/SilentSamurai/Speedy-API/actions/workflows/release.yml/badge.svg)

---

## Why Speedy?

- **Zero boilerplate** — no controllers, no DTOs, no repositories. Your JPA entities *are* the API.
- **Rich query DSL** — a JSON query language with comparison operators, logical `$and`/`$or`, field-to-field references, pattern matching, paging, ordering, and `$select` projections.
- **Relationship expansion** — pull in related entities to any depth with dot-notation `$expand` paths.
- **jOOQ-powered SQL** — queries compile to efficient SQL with automatic JOINs; tested against H2, PostgreSQL, MySQL, HSQLDB and SQLite.
- **Extensible** — lifecycle event handlers, custom validators, a rich set of validation annotations, and per-entity/per-field CRUD gating.
- **Request-scoped ABAC authorization** — dynamic, per-caller policies gate entities, fields, and rows, on top of static `@SpeedyAction` operation gating.
- **Conditional requests** — opt-in `@SpeedyETag` fields power `If-Match`/`If-None-Match` optimistic concurrency and `304`/`412` responses.
- **OpenAPI integration** — endpoints are described via springdoc for Swagger UI.
- **Typed Java client** — a fluent SDK for calling Speedy backends from Java (production via the zero-dependency JDK `HttpClient` or `RestTemplate`, tests via `MockMvc`).

---

## Getting Started

Speedy needs **Java 17** and **Spring Boot 3**. It is built and tested against Spring Boot 3.3.

### 1. Add the dependency

```xml
<dependency>
    <groupId>com.github.silentsamurai</groupId>
    <artifactId>spring-boot-starter-speedy-api</artifactId>
    <version>3.1.22</version>
</dependency>
```

The starter brings in everything needed for JPA entities: the metamodel processor, the jOOQ query backend, JSON, XML and
YAML support, and the Java client. The latest version is listed on
[Maven Central](https://central.sonatype.com/artifact/com.github.silentsamurai/spring-boot-starter-speedy-api).

### 2. Provide a configuration

Speedy activates only when an `ISpeedyConfiguration` bean is present. It needs a metamodel processor, a data source, a
SQL dialect, and a decision about who may do what:

```java
@Configuration
public class SpeedyConfig implements ISpeedyConfiguration {

    private final EntityManagerFactory entityManagerFactory;
    private final DataSource dataSource;

    public SpeedyConfig(EntityManagerFactory entityManagerFactory, DataSource dataSource) {
        this.entityManagerFactory = entityManagerFactory;
        this.dataSource = dataSource;
    }

    @Override
    public MetaModelProcessor metaModelProcessor() {
        return new JpaMetaModelProcessorV2(this, entityManagerFactory);
    }

    @Override
    public void register(ISpeedyRegistry registry) {
        // register event handlers and custom validators here
    }

    @Override
    public DataSource dataSourcePerReq() {
        return dataSource;   // return a tenant-specific DataSource for multi-tenancy
    }

    @Override
    public SpeedyDialect getDialect() {
        return SpeedyDialect.H2;
    }

    @Override
    public Optional<SpeedyAuthContext> authContextPerReq() {
        // Allows everything. Without this method every request is answered with 403.
        return Optional.of(PolicyBuilder.allowByDefault().build());
    }
}
```

> **Access is denied by default.** `authContextPerReq()` decides what the current caller may do, and an application that
> does not implement it rejects every request. `allowByDefault()` is a starting point for trying Speedy out; replace it
> with real rules before exposing the API. See the [policy guide](docs/policy-authorization.md).

### 3. Annotate your entities

Plain JPA entities are all Speedy needs:

```java
@Setter
@Getter
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    protected UUID id;

    @Column(name = "name", nullable = false, length = 250)
    private String name;

    @Column(name = "email", nullable = false, length = 250)
    private String email;

    @Column(name = "type", nullable = false, length = 512)
    private String type;

    @SpeedyAction(ActionType.READ)   // read-only field: never written via the API
    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
```

That's it — `User` is now a live REST resource.

> **Note:** Speedy-API does not authenticate callers or validate tokens; keep that in your application (for example,
> Spring Security filters in front of `/speedy/v1/**`). `@SpeedyAction` provides static operation gates that are the same
> for everyone, while `authContextPerReq()` authorizes the individual caller.

---

## REST API

All endpoints live under `/speedy/v1`.

| Method        | URI                       | Purpose                                                                      |
|---------------|---------------------------|------------------------------------------------------------------------------|
| `GET`         | `/{Entity}`               | List entities, filtered/paged/ordered/expanded via URL query params          |
| `GET`         | `/$metadata`              | Returns the full metamodel as JSON                                           |
| `POST`        | `/{Entity}/$query`        | Advanced query with a JSON body                                             |
| `POST`        | `/{Entity}/$aggregate`    | Counts, sums and averages per group ([docs](docs/aggregate-operation.md))   |
| `POST`        | `/{Entity}/$create`       | Bulk create from a JSON array                                               |
| `PATCH`       | `/{Entity}/$update`       | Partial update by primary key: omitted fields keep their value               |
| `PUT`         | `/{Entity}/$update`       | Full replace by primary key: omitted nullable fields are reset to null       |
| `DELETE`      | `/{Entity}/$delete`       | Bulk delete by primary-key array                                           |

A request with several items needs [`@SpeedyBulk`](docs/put-operation.md#allowing-bulk-requests-with-speedybulk) on the
entity; a single item always works.

### Example: query with the JSON DSL

```http
POST /speedy/v1/User/$query
Content-Type: application/json
Accept: application/json

{
    "$where": {
        "type": "ADMIN",
        "name": { "$matches": "J*" }
    },
    "$select": ["id", "name", "email"],
    "$orderBy": { "createdAt": "DESC" },
    "$page": { "$index": 0, "$size": 20 }
}
```

The query DSL supports comparison operators (`$eq`, `$ne`, `$lt`, `$gt`, `$lte`, `$gte`, `$in`, `$nin`, `$matches`, `$between`, `$isnull`, `$isnotnull`), logical operators (`$and`, `$or`), field-to-field references (`"salePrice": { "$lt": "$regularPrice" }`), multi-level `$expand` paths, `$select` projections, and `$select: ["$count"]` count queries. See the [Query docs](docs/query-operation.md) for the full reference.

---

## Java Client

Call a Speedy backend from Java with a fluent, type-safe client. It's library-agnostic — zero framework dependency
on the default classpath:

```java
import static com.github.silent.samurai.speedy.client.SpeedyQuery.*;

Speedy speedy = Speedy.connect("http://localhost:8080");

// Create
SpeedyResult created = speedy.create("Category")
        .field("name", "Electronics")
        .execute();

// Query
List<Category> categories = speedy.query("Category")
        .where(condition("name", eq("Electronics")))
        .execute()
        .list(Category.class);
```

Add it with:

```xml
<dependency>
    <groupId>com.github.silentsamurai</groupId>
    <artifactId>speedy-client</artifactId>
    <version>3.1.22</version>
</dependency>
```

A `MockMvc` transport (`SpeedyTest.mockMvc(mockMvc)`) makes it easy to drive Speedy endpoints from integration
tests, with built-in assertion helpers. See the [Java Client docs](docs/java-client.md).

---

## Modules

Speedy is a multi-module Maven project:

| Module                              | Purpose                                                                                   |
|-------------------------------------|-------------------------------------------------------------------------------------------|
| `speedy-commons`                    | Shared interfaces, `SpeedyValue` types, query/condition model, annotations, validation    |
| `speedy-core`                       | Spring-free request engine: handler chain, URI/JSON parsing, serialization and validation |
| `speedy-mp-jpa`    | Builds the metamodel by scanning JPA `@Entity` classes                                     |
| `speedy-mp-json` | Builds the metamodel from a JSON file                                                      |
| `speedy-qp-jooq`       | jOOQ-based SQL generation and query execution                                             |
| `speedy-io-json`                    | JSON serialization/deserialization support                                                |
| `speedy-io-xml`                     | XML serialization/deserialization support                                                 |
| `speedy-io-yaml`                    | YAML serialization/deserialization support                                                |
| `spring-boot-starter-speedy-api`    | Spring Boot auto-configuration and MVC controller adapter                                 |
| `speedy-client`                     | Framework-agnostic, fluent Java client SDK                                                 |
| `speedy-test-app`                   | Full Spring Boot integration-test application                                             |
| `jacoco-aggregate`                  | Aggregates code-coverage reports across modules                                           |

---

## Building

Requires JDK 17+ and Maven.

```bash
mvn clean install
```

This compiles every module and runs the test suite (unit tests plus `speedy-test-app` integration tests against an
in-memory H2 database). Pull requests also run the integration tests against PostgreSQL, MySQL, HSQLDB and SQLite.

---

## Documentation

Full documentation is published at **[silentsamurai.github.io/Speedy-API](https://silentsamurai.github.io/Speedy-API/)** and lives in [`docs/`](docs/README.md):

- [Getting Started](docs/getting-started.md)
- [Request-Scoped Authorization](docs/policy-authorization.md) · [Conditional Requests / ETags](docs/conditional-requests.md)
- [GET Operations](docs/get-operation.md) · [Query Operations](docs/query-operation.md) · [POST](docs/post-operation.md) · [PUT](docs/put-operation.md) · [DELETE](docs/delete-operation.md)
- [Field References](docs/field-references.md) · [Multi-Level Expansions](docs/multi-level-expansions.md) · [Metrics](docs/metrics.md)
- [Validation Rules](docs/validation-rules.md) · [Speedy Events](docs/speedy-events.md) · [Exception Handling](docs/exception-handling.md)
- [Custom Types](docs/custom-types.md) · [OpenAPI Integration](docs/api-docs.md)
- [Java Client](docs/java-client.md)

---

## License

Speedy-API is released under the [Apache License 2.0](LICENSE).

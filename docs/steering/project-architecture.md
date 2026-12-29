---
inclusion: auto
---

# Speedy-API — Project Architecture & Development Guide

## Overview

Speedy-API is a Java 17 / Spring Boot 3.3 framework that auto-generates REST APIs from JPA entities.
It reads JPA metadata at startup, builds an internal `MetaModel`, and exposes a full CRUD + query API
under `/speedy/v1/` without requiring per-entity controllers or repositories.

Version: see [Maven Central](https://central.sonatype.com/artifact/com.github.silentsamurai/spring-boot-starter-speedy-api)
(the POMs on `main` stay behind the released version)  
License: Apache 2.0  
Published to: Maven Central via Sonatype Central Portal

---

## Module Dependency Graph

```
speedy-commons          (shared interfaces, models, enums, annotations, exceptions)
    ├── speedy-mp-jpa         (JPA → MetaModel bridge)
    ├── speedy-client           (Java client SDK, MockMvc test support)
    ├── speedy-mp-json      (file-based MetaModel for non-JPA use)
    ├── speedy-qp-jooq        (jOOQ query execution)
    ├── speedy-io-json, speedy-io-xml, speedy-io-yaml  (wire formats)
    └── speedy-core             (core engine: handlers, serialization, OpenAPI)
            └── spring-boot-starter-speedy-api  (auto-configuration starter)
                    └── speedy-test-app         (integration test application)

jacoco-aggregate        (code coverage aggregation)
```

The starter also depends on the JPA, jOOQ, I/O and client modules, so an application needs only the starter.

The root Maven POM is a framework-neutral aggregator and dependency-management parent. It hands down only the shared
test libraries. Each module declares the libraries it actually uses. Spring Boot dependency management is imported
only by `spring-boot-starter-speedy-api` and `speedy-test-app`; it is not inherited by the library modules.
Consequently, `speedy-commons` and `speedy-core` have neither Spring Framework nor Spring Boot on their effective
dependency trees.

---

## Core Abstractions (speedy-commons)

These interfaces define the contract that all implementations must follow:

- `MetaModel` — registry of all entity metadata; lookup by entity name
- `EntityMetadata` — describes one entity: fields, keys, associations, allowed actions (READ/CREATE/UPDATE/REPLACE/DELETE/ALL)
- `FieldMetadata` — describes one field: column type, value type, nullability, associations, enum config, validation
  rules
- `KeyFieldMetadata` — extends FieldMetadata for primary key fields
- `SpeedyValue` — polymorphic value type (text, int, double, boolean, date, datetime, time, zoned datetime, enum,
  object, collection, null)
- `SpeedyEntity` — a map of field name → SpeedyValue, tied to an EntityMetadata
- `SpeedyQuery` — query model: from, where (BooleanCondition tree), orderBy, pageInfo, expand, select
- `QueryProcessor` — executes queries: `executeMany`, `executeCount`, `exists`, `create`, `update`, `replace`, `delete`
- `SpeedyBackend` — the port a database backend implements; `DefaultQueryProcessor` in `speedy-core` drives it
- `ISpeedyIoProvider` — the port a wire format implements
- `ISpeedyConfiguration` — user-provided config: MetaModelProcessor, DataSource, SpeedyDialect, event/validator
  registration, and the access policy of the current caller (denied by default)
- `ISpeedyRegistry` — registration point for `ISpeedyEventHandler` and `ISpeedyCustomValidation`

### Annotations

| Annotation         | Target       | Purpose                                                              |
|--------------------|--------------|----------------------------------------------------------------------|
| `@SpeedyAction`    | Entity/Field | Restrict allowed operations (READ, CREATE, UPDATE, REPLACE, DELETE, ALL) |
| `@SpeedyIgnore`    | Entity/Field | Exclude from MetaModel                                               |
| `@SpeedyType`      | Field        | Override the inferred ColumnType                                     |
| `@SpeedyEvent`     | Method       | Register lifecycle event handler (PRE/POST INSERT/UPDATE/DELETE)     |
| `@SpeedyValidator` | Method       | Register custom validation for CREATE/UPDATE/DELETE                  |
| `@SpeedyBulk`      | Entity class | Allow requests with several items                                    |
| `@SpeedyETag`      | Field        | Version field for `ETag` / `If-Match`                                |
| `@SpeedyAssociation` | Field      | Treat a scalar foreign key as an association                         |
| `@SpeedySensitive` | Entity/Field | Block use in `$field` references                                     |

### Value Types

`ValueType` enum:
`TEXT, INT, FLOAT, BOOL, DATE, DATE_TIME, TIME, ZONED_DATE_TIME, ENUM, ENUM_ORD, OBJECT, COLLECTION, NULL`

### Database Dialects

`SpeedyDialect` enum mirrors jOOQ's `SQLDialect`. Common values: `H2`, `POSTGRES`, `MYSQL`, `ORACLE`, `SQLSERVER`,
`SQLITE`, `MARIADB`, `HSQLDB`. H2, PostgreSQL, MySQL, HSQLDB and SQLite are tested in CI.

---

## Request Processing Pipeline (speedy-core)

In Spring Boot applications, the starter's `SpeedyApiController` delegates requests to the
Spring-free `SpeedyFactory.processReqV2()` engine in `speedy-core`.
Processing is orchestrated in phases, each a `List<Handler>` iterated sequentially in `DefaultSpeedyEngine.run()`: parse
the URI, headers and operation, select the wire formats, then run the chain of the operation. The dispatch switch lives
in `processReqV2()`.

The chains, their order and what each handler does are described in
[AGENTS.md](../../AGENTS.md#request-processing-flow).

### Key Design Decisions

- Sub-chains are immutable after construction — no runtime modification
- `SpeedyContext` is the mutable, typed state bag that flows through the chain
- `QueryProcessor` is cached per unique `DataSource` returned by `dataSourcePerReq()`. For single-tenant apps this means
  one `QueryProcessor` (and one JOOQ `DSLContext`) for the application lifetime. Multi-tenant deployments automatically
  get a cached instance per tenant's DataSource.
- jOOQ is used for SQL generation and execution (not JPA/Hibernate at runtime), implemented in
  `speedy-qp-jooq`
- JPA/Hibernate is only used at startup for metadata introspection via `EntityManagerFactory`

---

## URL Query DSL

GET requests use a custom URL syntax parsed by `SpeedyUriContext`:

```
/speedy/v1/{Entity}                              — get all
/speedy/v1/{Entity}?field=value                  — filter by field
/speedy/v1/{Entity}?$orderBy=name&$pageSize=10   — ordering + pagination
```

POST `$query` requests use a JSON body parsed by `StructureToQuery`:

```json
{
  "$where": { "name": "Widget" },
  "$orderBy": { "name": "ASC" },
  "$page": { "$index": 0, "$size": 10 },
  "$expand": ["Category"],
  "$select": ["name", "price", "category"]
}
```

See [GET Operations](../get-operation.md) and [QUERY Operations](../query-operation.md) for the full syntax.

---

## Event System

Events are annotation-driven. Implement `ISpeedyEventHandler`, annotate methods with `@SpeedyEvent`:

```java
@SpeedyEvent(value = "Product", eventType = {SpeedyEventType.PRE_INSERT})
public void onProductInsert(Product product) { ... }
```

Event types: `PRE_INSERT`, `PRE_UPDATE`, `PRE_DELETE`, `POST_INSERT`, `POST_UPDATE`, `POST_DELETE`

Handler methods receive either a `SpeedyEntity` or a typed Java entity (auto-converted via `SpeedyToJava`/
`JavaToSpeedy`). Modifications to the entity in PRE events are persisted. Throwing `SpeedyHttpException` from a
handler propagates the error to the client.

Register handlers via `ISpeedyConfiguration.register(registry)`:

```java
registry.registerEventHandler(myEventHandler);
```

---

## Validation System

Custom validators implement `ISpeedyCustomValidation` and annotate methods with `@SpeedyValidator`:

```java
@SpeedyValidator(entity = "Category", requests = SpeedyValidationRequestType.CREATE)
public boolean validateCategory(Category category) {
    return category.getName() != null && !category.getName().isEmpty();
}
```

- Return `boolean` — `false` throws `BadRequestException`
- Or throw `SpeedyHttpException` directly for custom error responses
- Validators can accept `SpeedyEntity` or typed Java entity (auto-converted)
- `DefaultFieldValidator` (checks nullability, required fields, field-level rules from annotations) runs by default;
  a custom validator runs **in addition** to it (default first, then custom)
- Set `@SpeedyValidator(..., replacesDefault = true)` to skip `DefaultFieldValidator` and let the custom validator take
  full ownership of that entity + request type

Register via: `registry.registerValidator(myValidator);`

---

## MetaModel Implementations

### JPA (speedy-mp-jpa)

`JpaMetaModelProcessorV2` reads `EntityManagerFactory` metadata at startup. Supports:

- All JPA entity annotations
- Composite keys
- Associations (ManyToOne, OneToMany, etc.)
- Jakarta Validation annotations for field rules

### Static/File-based (speedy-mp-json)

Reads entity metadata from JSON files. Useful for non-JPA data sources.

---

## Spring Boot Integration

Add `spring-boot-starter-speedy-api` dependency. The auto-configuration:

1. Detects an `ISpeedyConfiguration` bean
2. Creates `SpeedyFactory` (builds MetaModel, event processor, validation processor, handler chain)
3. Creates `SpeedyOpenApiCustomizer` for OpenAPI/Swagger doc generation
4. Creates and registers the Spring MVC `SpeedyApiController` adapter at `/speedy/v1/**`

User must provide:

```java
@Configuration
public class SpeedyConfig implements ISpeedyConfiguration {
    @Override public MetaModelProcessor metaModelProcessor() { ... }
    @Override public void register(ISpeedyRegistry registry) { ... }
    @Override public DataSource dataSourcePerReq() { ... }
    @Override public SpeedyDialect getDialect() { ... }
    @Override public Optional<SpeedyAuthContext> authContextPerReq() { ... }  // without it, every request gets 403
}
```

---

## Build & Test

```bash
# Full build + test
mvn clean install

# Compile only (skip tests)
mvn clean compile -DskipTests

# Run specific module tests
mvn test -pl speedy-test-app -am
```

- Java 17 required
- Tests use an H2 in-memory database; `SPRING_PROFILES_ACTIVE` selects another one
- Test app generates OpenAPI client code via `openapi-generator-maven-plugin`
- JaCoCo coverage reports generated per module + aggregated in `jacoco-aggregate`

---

## CI/CD Pipelines

| Workflow      | Trigger                                      | Action                                                                                  |
|---------------|----------------------------------------------|-----------------------------------------------------------------------------------------|
| `main.yml`    | PR to `main`                                 | `mvn clean install`, then the test app on Postgres, MySQL, HSQLDB and SQLite, then a release dry run |
| `release.yml` | Push to `main`, unless only docs/CI changed; or by hand | Wait 5 minutes, then release the newest commit of `main`: take major.minor from `pom.xml` and the next patch from the release tags, GPG sign, deploy to Maven Central, push the tag |

---

## Coding Conventions

- Package root: `com.github.silent.samurai.speedy`
- Lombok used for `@Getter`, `@Setter`, `@Slf4j`, `@Builder` on classes
- All exceptions extend `SpeedyHttpException` (carries HTTP status code)
- Handler pattern: implement `Handler` interface, accept `SpeedyContext`, no `next` reference (iteration is external
  in `DefaultSpeedyEngine.run()`)
- New entity types/fields: add to JPA entities, MetaModel picks them up automatically
- New CRUD behavior: add/modify handlers in the relevant sub-chain (wired in `DefaultSpeedyEngine` constructor)
- New query operators: extend `ConditionOperator` enum + `ConditionFactory` + `speedy-qp-jooq` query
  builder
- Serialization: `DefaultResponseSerializer` for response output, `DefaultRequestParser` for input, both on top of an
  `ISpeedyIoProvider`

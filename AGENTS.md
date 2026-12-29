# AGENTS.md

<!-- SPECKIT START -->
<!-- SPECKIT END -->

## Architecture

### Multi-Module Maven Project

| Module                           | Layer              | Purpose |
|----------------------------------|--------------------|---------|
| `speedy-commons`                 | Shared Library     | Interfaces, enums, `SpeedyValue` types, `SpeedyQuery`/`Condition` model, annotations, metadata builders, type conversion, request policies, validation rules, and the backend and I/O ports. Spring-free; uses JDK JavaBean introspection for POJO conversion and `jakarta.servlet-api` for the response writer interface. |
| `speedy-core`                    | Core Engine        | Spring-free handler chains, URI/body parsing, response serialization, event/validation processing, OpenAPI generation, and `DefaultQueryProcessor`, the backend-neutral half of persistence. |
| `speedy-mp-jpa`                  | JPA Bridge         | `JpaMetaModelProcessorV2` scans `EntityManagerFactory` to build the `MetaModel` from `@Entity` classes. |
| `speedy-mp-json`                 | Static Bridge      | `FileMetaModelProcessor` builds the `MetaModel` from a JSON file. |
| `speedy-qp-jooq`                 | jOOQ Backend       | `JooqBackend` implements the `SpeedyBackend` port; `JooqQueryBuilder`, `JooqPkQueryBuilder`, `TypeConverter`, and one dialect class per database family. |
| `speedy-io-json`, `-xml`, `-yaml` | Wire Formats      | One `ISpeedyIoProvider` each, discovered through `ServiceLoader` and selected by content type. |
| `spring-boot-starter-speedy-api` | Auto-Configuration | `SpeedyApiAutoConfiguration` conditionally creates the `SpeedyFactory`, `SpeedyApiController`, and `SpeedyOpenApiCustomizer` beans and applies the `speedy.api.*` limit properties. Entry point: `META-INF/spring/...AutoConfiguration.imports`. |
| `speedy-client`                  | Client SDK         | Fluent Java client (`Speedy`) with request builders for get, query, create, update, replace, delete, pluggable transports, and the MockMvc-based `SpeedyTest`. |
| `speedy-test-app`                | Integration Tests  | Full Spring Boot app with sample JPA entities, config, event handlers, validators. |
| `jacoco-aggregate`               | Coverage           | Aggregates JaCoCo reports across all modules. |

The root Maven POM is framework-neutral. The only dependencies it hands down are the shared test libraries (JUnit,
Mockito, AssertJ); each module declares the libraries it actually uses. Only `spring-boot-starter-speedy-api` and
`speedy-test-app` import the Spring Boot BOM; Boot dependency management does not flow into the library modules.

### Request Processing Flow

In Spring Boot applications, requests enter through the starter's `SpeedyApiController` (`/speedy/v1/**`) and are delegated to the Spring-free `SpeedyFactory.processReqV2()` engine.
Processing is orchestrated in phases via **multiple sub-chains** (each a `List<Handler>` iterated with a simple `for`
loop in `DefaultSpeedyEngine.run()`). The switch dispatch lives in `processReqV2()` itself, not inside a handler.

```
SpeedyFactory.processReqV2()            — tells the SpeedyRequestListener before step 1 and after step 8
├── 1. engine.prepare(ctx)              — QueryProcessor (cached per DataSource) and PolicyEngine for this caller
├── 2. engine.parseUri(ctx)             — UriParserHandler
├── 3. engine.parseHeaders(ctx)         — RequestParserHandler
├── 4. engine.resolveOperation(ctx)     — OperationResolverHandler
├── 5. engine.selectSerializer(ctx)     — SerializerSelectionHandler
├── 6. engine.selectBodyParser(ctx)     — ParserSelectionHandler
├── 7. switch (type)                    — SINGLE dispatch: operations with a body parse it, then run their chain
│      GET_LIST, QUERY, AGGREGATE, CREATE, UPDATE (PATCH), REPLACE (PUT), DELETE, METADATA
└── 8. serializer.write(resp, response) — write the response directly (not via a handler)
```

The operation chains, without the no-op `HeadHandler` and `TailHandler` at either end:

| Chain    | Handlers, in order |
|----------|--------------------|
| GET      | `SpeedyActionCheckHandler` → `ReadQueryPolicyHandler` → `RequestValidationHandler` → `GetHandler` → `ConditionalGetHandler` → `ReadFieldFilterHandler` |
| QUERY    | `SpeedyActionCheckHandler` → `ReadQueryPolicyHandler` → `RequestValidationHandler` → `QueryHandler` → `ReadFieldFilterHandler` |
| AGGREGATE | `SpeedyActionCheckHandler` → `AggregatePolicyHandler` → `RequestValidationHandler` → `AggregateHandler` |
| CREATE   | `SpeedyActionCheckHandler` → `CreateRequestPolicyHandler` → `IsBulkEnableCheckHandler` → `AbsentInDbCheckHandler` → `EtagStampHandler` → `CreatePreEventHandler` → `RequestValidationHandler` → `CreateHandler` → `WriteEtagHandler` |
| UPDATE   | `SpeedyActionCheckHandler` → `WriteRequestPolicyHandler` → `IsBulkEnableCheckHandler` → `ExistsInDbCheckHandler` → `UpdateAuthorizationPreflight` → `PreconditionCheckHandler` → `EtagStampHandler` → `UpdatePreEventHandler` → `RequestValidationHandler` → `UpdateHandler` → `WriteEtagHandler` → `ReadFieldFilterHandler` |
| REPLACE  | As UPDATE, with `ReplaceHandler` and the `REPLACE` permission |
| DELETE   | `SpeedyActionCheckHandler` → `WriteRequestPolicyHandler` → `IsBulkEnableCheckHandler` → `ExistsInDbCheckHandler` → `DeleteRowPolicyPreflightHandler` → `PreconditionCheckHandler` → `RequestValidationHandler` → `DeletePreEventHandler` → `DeleteHandler` |
| METADATA | `MetadataHandler` |

**The order is a security property.** Nothing may tell a caller about stored rows before the checks that decide whether
the caller may know: static gate, then request policy, then database lookups. A write that returns the row is also a
read, so its chain ends with `ReadFieldFilterHandler`.

**Every operation has one method and path.** Applications protect these URLs with rules of their own, so a second URL for an
operation is a way around them. (`$metadata` is the exception: it is also there below each entity.) `ResourcePath` holds the
table of all operations and is the only code that reads the path; do not cut or match parts of it anywhere else.

**A group has no rows to filter.** What a number was calculated from cannot be told afterwards, so `$aggregate` decides
everything in `AggregatePolicyHandler`, before the query. Row rules reach a query only through `ReadPolicy`, which combines
them with the caller's filter by AND, also if that filter starts with `$or`.

**Rows go to the policy through `PolicyRows`.** A row holds only the key of what it links to. `PolicyRows` adds the linked
rows that rules test, always from the database, because in a create request the caller could make them up. Handlers that
decide about rows must use it instead of handing the plain row to `PolicyEngine.isAuthorized`.

**Rule values take the type of the field.** The same rule becomes part of a query for a read, and is checked on a loaded row
for a write. Both get its values from `ComparedValue`, so that they decide the same. Never compare a number as text.

**Handler responsibilities:**

| Handler                            | What it does |
|------------------------------------|--------------|
| `UriParserHandler`                 | Parses the request URI via `SpeedyUriContext` into the target `EntityMetadata` and a `SpeedyQuery`. |
| `RequestParserHandler`             | Reads the HTTP method (HEAD counts as GET), headers and raw body, enforcing the body size limit. |
| `OperationResolverHandler`         | Finds the `SpeedyRequestType` for the method and path in the table of `ResourcePath`; refuses what is not in it. |
| `ParserSelectionHandler` / `SerializerSelectionHandler` | Select the wire format from `Content-Type` / `Accept` via `ContentNegotiationManager`. |
| `{Query,Aggregate,Create,Update,Delete}BodyParserHandler` | Parse the body into the matching `SpeedyBody`. No database access and no authorization here. |
| `SpeedyActionCheckHandler`         | Static `@SpeedyAction` gate, parameterized by `PermissionType`. |
| `ReadQueryPolicyHandler`           | Read policy before the query runs: entity gate, fields used in filters and sorting, injected row conditions. |
| `AggregatePolicyHandler`           | Read policy for `$aggregate`: entity gate, all fields used, injected row conditions. |
| `ReadFieldFilterHandler`           | Read policy on the response: drops fields the caller may not read. |
| `CreateRequestPolicyHandler`       | Entity and field policy for the submitted values, and for the stored rows they link to if a rule tests one (`category.name`). |
| `WriteRequestPolicyHandler`        | Policy for PATCH/PUT/DELETE that needs no row. |
| `UpdateAuthorizationPreflight`     | PATCH/PUT policy against the stored rows, including the fields a PUT clears. |
| `DeleteRowPolicyPreflightHandler`  | DELETE policy against the stored rows. |
| `IsBulkEnableCheckHandler`         | Rejects multi-item requests unless `@SpeedyBulk` allows them. |
| `ExistsInDbCheckHandler` / `AbsentInDbCheckHandler` | Targets of PATCH/PUT/DELETE must exist; keys supplied to a create must not. |
| `PreconditionCheckHandler`         | Checks `If-Match` and publishes the matched version as `ExpectedVersion`, which the write makes part of its SQL. |
| `EtagStampHandler` / `WriteEtagHandler` / `ConditionalGetHandler` | Stamp the `@SpeedyETag` field; return the `ETag` header; answer `If-None-Match`. |
| `{Create,Update,Delete}PreEventHandler` | Fire the `PRE_*` events. |
| `RequestValidationHandler`         | Default and custom validation. |
| `GetHandler`, `QueryHandler`       | Run the query, or the count query. |
| `AggregateHandler`                 | Runs an `AggregateQuery` and returns its groups. |
| `CreateHandler`, `UpdateHandler`, `ReplaceHandler`, `DeleteHandler` | Write all items in one transaction and fire the `POST_*` events. |
| `MetadataHandler`                  | Returns the metamodel for `$metadata`. |

Sub-chains are assembled inline in the `DefaultSpeedyEngine` constructor. Handlers do **not** hold a `next` reference.

### Metrics

`SpeedyFactory` tells a `SpeedyRequestListener` (commons) about every request, also about refused ones. Entity and
operation come from `RequestTarget`, which reads only the method and path. In the starter, `ObservedRequests` turns this
into the Micrometer observation `speedy.requests`; `speedy-core` knows neither Micrometer nor Spring. Labels must have few
possible values: never a row key, a user, or text from the URL that is not a known entity.

### SpeedyContext (Mutable State Object)

`SpeedyContext` flows through the entire chain. It is a typed bag: values are stored under their class and read with
`get(Type)`, which fails if the value is missing, or `find(Type)`, which returns an `Optional`.

- **Set at construction:** `ISpeedyConfiguration`, `SpeedyDialect`, `MetaModel`, `EventProcessor`, `ValidationProcessor`,
  `ConversionContext`, `HttpServletRequest`, `HttpServletResponse`
- **Set along the way:** `QueryProcessor`, `PolicyEngine`, `SpeedyUriContext`, `SpeedyHttpMethod`, `SpeedyHeaders`, raw
  body, `SpeedyRequestType`, `IResponseSerializerV2`, `IRequestBodyParser`, `SpeedyBody`, `DbCheckEntities`,
  `ExpectedVersion`, `SpeedyResponse`

### SPI / Pluggability

Users integrate by implementing **`ISpeedyConfiguration`**:

- `metaModelProcessor()` — provide `JpaMetaModelProcessorV2` or `FileMetaModelProcessor`
- `register(ISpeedyRegistry)` — register `ISpeedyEventHandler` (lifecycle) and `ISpeedyCustomValidation` (validators)
- `dataSourcePerReq()` — DataSource per request (supports multi-tenancy)
- `getDialect()` — `SpeedyDialect` enum (H2, PostgreSQL, MySQL, etc.)
- `authContextPerReq()` — what the current caller may do. **Defaults to denying everything**
- `typeModules()`, limits such as `getMaxPageSize()`, and `queryBackend()` — optional

A `SpeedyRequestListener` can be passed to the `SpeedyFactory` constructor; the starter uses it for metrics.

Two more extension points are found through `ServiceLoader`: `QueryProcessorFactory` (persistence backend) and
`ISpeedyIoProvider` (wire format).

### Persistence (speedy-core and speedy-qp-jooq)

- **`DefaultQueryProcessor`** (core) — orchestration shared by all backends: flattening entities to columns
  (`SpeedyToRecord`), assembling rows into entities and resolving `$expand` (`RecordToSpeedy`), exception translation
- **`SpeedyBackend`** (commons) — the port a backend implements: `RowReader`, `RowWriter`, `BackendSession`
- **`JooqBackend`** — the jOOQ implementation, including batched inserts, generated-key read-back, and the conditional
  writes behind `If-Match`. Always bind values: jOOQ and drivers quote the SQL of a failed statement in exceptions
- **`JooqConditions`** — translates the condition tree into jOOQ `Condition`s with automatic JOINs for associations
- **`JooqQueryBuilder`** — the statement for a `SpeedyQuery`, which returns rows
- **`JooqAggregateBuilder`** — the statement for an `AggregateQuery`, which returns groups. Its columns are read by position
- **`JooqPkQueryBuilder`** — primary key lookups and conditions
- **`dialect/`** — everything database-specific: identifier case, column types, comparisons, cutting dates to a period,
  error codes, `RETURNING`

### REST API Endpoints

Base path: `/speedy/v1/{EntityName}`

| Method        | URI                 | Purpose                                                                                      |
|---------------|---------------------|----------------------------------------------------------------------------------------------|
| `GET`         | `/{Entity}`         | List entities with URL query params                                                          |
| `GET`         | `/$metadata`        | Returns full metamodel as JSON                                                               |
| `POST`        | `/{Entity}/$query`  | Advanced query with JSON body (`$from`, `$where`, `$orderBy`, `$page`, `$expand`, `$select`) |
| `POST`        | `/{Entity}/$aggregate` | Numbers over groups of rows (`$where`, `$groupBy`, `$aggregate`, `$having`, `$orderBy`, `$page`) |
| `POST`        | `/{Entity}/$create` | Bulk create from JSON array                                                                  |
| `PATCH`       | `/{Entity}/$update` | Partial update by PK in body                                                                 |
| `PUT`         | `/{Entity}/$update` | Full replace by PK in body; omitted nullable fields are reset                                |
| `DELETE`      | `/{Entity}/$delete` | Bulk delete by PK array                                                                      |

### Error Handling

Exception hierarchy: `SpeedyHttpException` (checked) with subclasses `BadRequestException` (400), `ForbiddenException`
(403), `NotFoundException` (404), `PreconditionFailedException` (412), `PayloadTooLargeException` (413),
`InternalServerError` (500), `NotImplementedException` (501), and `SpeedyHttpRuntimeException` (unchecked variant).

`SpeedyFactory.processReqV2()` catches everything except `Error` at the top level. `DefaultExceptionMapper` turns the
exception into a status and message, asking the application's `@SpeedyControllerAdvice` handlers first and masking the
message of unhandled 5xx errors. The response (`{"status":..., "message":..., "timestamp":...}`) is written with the
negotiated serializer. Native database errors are translated by `SpeedyBackend.classify()`.

A 4xx is logged as one line at WARN that names the root cause if the refusal goes back to one, with the stack trace at DEBUG;
a 5xx is logged at ERROR with its stack trace.

Validation errors from `DefaultFieldValidator` are accumulated and thrown as a single `BadRequestException`.

### Annotations

All in `speedy-commons/.../annotations/`:

- `@SpeedyEvent` — marks event handler methods (`value` = entity name, `eventType` = array of `SpeedyEventType`)
- `@SpeedyValidator` — marks custom validator methods (`entity` = entity name, `requests` = array of
  `SpeedyValidationRequestType`, `replacesDefault` = skip the built-in checks)
- `@SpeedyAction` — gates operations per entity/field (`ActionType[]`: READ, CREATE, UPDATE, REPLACE, DELETE, ALL)
- `@SpeedyBulk` — allows requests with several items, per `BulkOperation`
- `@SpeedyETag` — the field Speedy uses as the version for `ETag` / `If-Match`
- `@SpeedyAssociation` — treats a scalar foreign-key column as an association
- `@SpeedyControllerAdvice` — marker for classes that contain `@SpeedyExceptionHandler` methods; scanned by
  `AdviceExceptionMapper`
- `@SpeedyExceptionHandler` — method-level, maps `Throwable` types to an HTTP `status` and optional custom message (
  `value` = exception classes, `status` = HTTP code, default 500)
- `@SpeedyIgnore` — excludes entity/field from metamodel
- `@SpeedyType` — overrides column type in metamodel
- `@SpeedySensitive` — marks entity/field as blocked from `$` field references
- Validation annotations: `@SpeedyMin`, `@SpeedyMax`, `@SpeedyLength`, `@SpeedyRegex`, `@SpeedyEmail`, `@SpeedyUrl`,
  `@SpeedyFuture`, `@SpeedyPast`, `@SpeedyDateWithFormat`, `@SpeedyDateRange`, `@SpeedyNotBlank`, `@SpeedyPositive`,
  `@SpeedyNegative`, `@SpeedyDigits`, `@SpeedyDecimalMax`, `@SpeedyDecimalMin`, `@SpeedyPositiveOrZero`,
  `@SpeedyNegativeOrZero`

---

## Documentation

User-facing documentation lives in [`docs/`](docs/README.md). Keep docs updated when adding new features.

---

## Design Patterns

### Chain of Responsibility

The handlers are arranged in **multiple sub-chains** (one per lifecycle phase), each a `List<Handler>` iterated
sequentially via a `for` loop in `DefaultSpeedyEngine.run()`. Handlers do **not** hold a `next` reference and are unaware
of their position in the chain.

### Builder Pattern

- **`MetaModelBuilder`** / `EntityBuilder` / `FieldBuilder` / `KeyFieldBuilder` — fluent API for constructing the
  metamodel. Entry point: `MetadataBuilder.builder()`.
- **`PolicyBuilder`** — builds the request-scoped `SpeedyAuthContext`.
- **`Speedy`** (Java client) — fluent builders for get/query/create/update/replace/delete requests.

### Strategy Pattern

- **`SpeedyBackend`** interface — implemented by `JooqBackend` (in `speedy-qp-jooq`), swappable for other databases;
  `DefaultQueryProcessor` drives whichever is present.
- **`MetaModelProcessor`** interface — `JpaMetaModelProcessorV2` (JPA scan) or `FileMetaModelProcessor` (JSON file).
- **`ISpeedyIoProvider`** interface — JSON, XML and YAML readers and writers. `DefaultRequestParser` and
  `DefaultResponseSerializer` are format-agnostic and work on top of them.
- **`SpeedyTransport`** interface (Java client) — JDK `HttpClient`, `RestTemplate`, `MockMvc`.
- **`TypeConverter`** — type conversion between `SpeedyValue` and DB types (jOOQ backend, dialect-aware).
- **`FieldRule`** / **`QueryRule`** interfaces — composable validation rules for values and for queries.

### SPI / Plugin Pattern

- **`ISpeedyConfiguration`** — primary SPI users must implement.
- **`ISpeedyEventHandler`** and **`ISpeedyCustomValidation`** — marker interfaces; methods discovered via `@SpeedyEvent`
  and `@SpeedyValidator`.

### Observer / Event-Driven Pattern

`EventProcessor` scans handler beans for `@SpeedyEvent` methods, builds a
`Map<SpeedyEventType, Map<String, List<EventHandlerMetadata>>>` registry. Events: PRE_INSERT, POST_INSERT,
PRE_UPDATE, POST_UPDATE, PRE_DELETE, POST_DELETE. Entities are auto-converted between `SpeedyEntity` and Java POJOs for
handler method parameters.

### Template Method Pattern

`DefaultFieldValidator.validate()` enforces required fields first, then delegates optional field validation to a
composable list of `FieldRule` objects.

### Value Object

`SpeedyValue` hierarchy (`SpeedyText`, `SpeedyInt`, `SpeedyDouble`, `SpeedyDate`, `SpeedyDateTime`, `SpeedyBoolean`,
`SpeedyEnum`, `SpeedyNull`, `SpeedyCollection`, `SpeedyEntity`) provides a uniform internal type representation
decoupled from the database.

---

## Test Strategy

### Frameworks

- **JUnit Jupiter 5** (via `spring-boot-starter-test`)
- **MockMvc** (`@AutoConfigureMockMvc`) for HTTP integration testing
- **Hamcrest** matchers (`Matchers.hasSize()`, `jsonPath`)
- **JaCoCo** Maven plugin 0.8.13 for code coverage
- **Grafana k6** (`k6-load-test/`) for load testing
- **Python** (`db-tests/run-test.py`) for external DB test automation

### Module-Level Test Organization

| Module                        | Location (under `src/test/java/.../speedy/`)                                   | Test Type |
|-------------------------------|--------------------------------------------------------------------------------|-----------|
| `speedy-commons`              | `conversion/`, `metadata/`, `models/`, `policy/`, `validation/rules/`, `utils/` | Unit tests for value types, conversion, metadata builders, policies, rules |
| `speedy-core`                 | `backend/`, `handlers/`, `parser/`, `policy/`, `serialization/`, `validation/`  | Unit tests for the engine, URI and body parsing, validation |
| `speedy-mp-jpa`               | `jpa/impl/`                                                                    | Unit tests for the JPA metamodel processor |
| `speedy-mp-json`              | `file/impl/`                                                                   | Unit tests for the file-based metamodel |
| `speedy-qp-jooq`              | `jooq/impl/`                                                                   | Unit tests for dialects, SQL generation, type conversion |
| `speedy-io-*`                 | `json/`, `xml/`, `yaml/`                                                       | Unit tests for the wire formats |
| `spring-boot-starter-speedy-api` | (root)                                                                      | Auto-configuration conditions and properties |
| `speedy-client`               | `client/`                                                                      | Unit tests for builders, formats, transports |
| `speedy-test-app`             | `url/`, `query/`, `entity/`, `client/`, `policy/`, `bulk/`, `transaction/`, `io/`, `validation/`, `metrics/` | **Integration tests** (`@SpringBootTest`) |

### Integration Test Structure (`speedy-test-app`)

- Annotated with `@SpringBootTest(webEnvironment = MOCK)` + `@AutoConfigureMockMvc`
- H2 in-memory database by default (`jdbc:h2:mem:bootapp;DB_CLOSE_DELAY=-1`). Set `SPRING_PROFILES_ACTIVE` to `hsqldb` or
  `sqlite` to run against those, also embedded, or to `postgres` or `mysql` with a running server (`db-tests/run-test.py`)
- All test classes in one JVM share the database, and their order differs between machines. A test must find its own rows
  by a value only it uses, and remove them if other tests count rows
- Use `PolicyTestConfiguration` to run a request under a specific policy; everything else runs with `allowByDefault()`

## Coding Conventions

### Debug Logging

Always pass the exception object as the last argument to SLF4J log methods to print the full stack trace. Never call
`.getMessage()` or pass exception message strings alone — that hides the root cause location.

**Bad:**

```java
log.info("Entity #{} failed: {}",i, e.getMessage());
```

**Good:**

```java
log.info("Entity #{} failed",i, e);
```

The one exception is a request that the caller got wrong: `SpeedyFactory.logFailure` writes one line and keeps the stack
trace for DEBUG.

### CI/CD

- **`main.yml`**: PR checks on `main`. Runs `mvn clean install` (H2); if it passes and the PR touches code, runs the
  `speedy-test-app` suite against Postgres and MySQL containers and against HSQLDB and SQLite, then a release dry run
  (credentials, GPG key, Central Portal)
- **`release.yml`**: starts on every push to `main` that changes more than docs, Markdown, load tests or `.github`, and
  waits for 5 minutes. Then it releases the newest commit of `main`, so merges that are close together become one version.
  Sets the version with `update-patch-version.sh`, signs, publishes, and pushes the tag `v<version>`. Only one release
  runs at a time. The 5 minutes are the wait timer of the `release-wait` environment in the repository settings; start the
  workflow by hand to release without it

**Release versions.** Never commit a patch bump to `main`. The patch is one more than the highest `v<major>.<minor>.*` tag,
and the bumped POMs are committed only on the new tag, so the patch in the POMs on `main` is behind the released one on
purpose. Major and minor come from the root `pom.xml`. To start a new line, change the version in all modules in a pull
request; the next release gets exactly that version, and later ones count on from it:

```shell
mvn versions:set -DnewVersion=3.2.0 -DprocessAllModules=true -DgenerateBackupPoms=false
```

`./update-patch-version.sh --dry-run` prints the version the next release gets. The PR checks run it too.

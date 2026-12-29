# Getting Started with Speedy

Speedy needs **Java 17** and **Spring Boot 3**. It is built and tested against Spring Boot 3.3.

### Maven Dependency

```xml
<dependency>
    <groupId>com.github.silentsamurai</groupId>
    <artifactId>spring-boot-starter-speedy-api</artifactId>
    <version>3.1.22</version>
</dependency>
```

The starter brings in everything needed for JPA entities: the metamodel processor, the jOOQ query backend, and JSON, XML
and YAML support. The latest version is listed on
[Maven Central](https://central.sonatype.com/artifact/com.github.silentsamurai/spring-boot-starter-speedy-api).

### Speedy Config

Speedy is not activated unless a bean implementing `ISpeedyConfiguration` exists:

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

| Method                 | What it provides                                                                                   |
|------------------------|----------------------------------------------------------------------------------------------------|
| `metaModelProcessor()` | Where the entities come from: `JpaMetaModelProcessorV2`, or `FileMetaModelProcessor` for a JSON file |
| `register(registry)`   | Your [event handlers](speedy-events.md), [validators](validation-rules.md) and [exception advice](exception-handling.md) |
| `dataSourcePerReq()`   | The `DataSource` for the current request                                                           |
| `getDialect()`         | The database's SQL dialect. H2, PostgreSQL, MySQL, HSQLDB and SQLite are tested                     |
| `authContextPerReq()`  | What the current caller may do, see [below](#per-user-access-control)                    |

> **Access is denied by default.** An application that does not implement `authContextPerReq()` rejects every request
> with `403`. `allowByDefault()` is a starting point for trying Speedy out; replace it with real rules before exposing
> the API.

> **Note:** The `QueryProcessor` (and its underlying JOOQ `DSLContext`) is cached per unique `DataSource` instance
> returned by `dataSourcePerReq()`. A new instance is only created when the `DataSource` reference changes — for example
> when switching tenant databases in a multi-tenant setup. Most single-tenant applications will see exactly one
`QueryProcessor` created for the application lifetime.

### Request Limits

Each limit can be set by overriding the method on `ISpeedyConfiguration`. Three of them can also be set as application
properties, in which case the property wins.

| `ISpeedyConfiguration` method | Property                              | Default | Limits                                            |
|-------------------------------|---------------------------------------|---------|---------------------------------------------------|
| `getDefaultPageSize()`        | —                                     | 20      | Rows returned when no page size is given          |
| `getMaxPageSize()`            | —                                     | 1000    | Largest page size a client may ask for            |
| `getMaxRequestBodySize()`     | `speedy.api.max-request-body-size`    | 1 MB    | Request body; larger ones get `413`               |
| `getMaxQueryStringLength()`   | `speedy.api.max-query-string-length`  | 2048    | Length of a GET URL after the base path, decoded  |
| `getMaxFilterCount()`         | `speedy.api.max-filter-count`         | 100     | Conditions in one query                           |
| `getMaxConditionDepth()`      | —                                     | 5       | Nesting of `$and` / `$or` groups                  |
| `getMaxExpandCount()`         | —                                     | 10      | `$expand` entries in one query                    |

```properties
speedy.api.max-request-body-size=5MB
```

### Jpa Entity

Configure Jpa Entity so that speedy can retrieve the resource details

**User Entity**

```java

@Setter
@Getter
@Table(name = "users")
@Entity
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    protected UUID id;

    @Column(name = "name", nullable = false, length = 250)
    private String name;

    @Column(name = "phone_no", nullable = false, length = 15)
    private String phoneNo;

    @Column(name = "email", nullable = false, length = 250)
    private String email;

    @Column(name = "type", nullable = false, length = 512)
    private String type;

    @SpeedyAction(ActionType.READ)
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @SpeedyAction(ActionType.READ)
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @SpeedyAction(ActionType.READ)
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "last_login_at")
    private LocalDate lastLoginDate;

    @Column(name = "login_count")
    private Integer loginCount;
}
```

### Authentication & Authorization

Speedy-API is a library — it does **not** authenticate callers or decode tokens. Authentication belongs to the
consuming application (for example, Spring Security filters) before requests reach `/speedy/v1/**`.

#### Securing Endpoints with Spring Security

```java

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/speedy/v1/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(GET, "/speedy/v1/$metadata").permitAll()
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
```

Replace `oauth2ResourceServer` with any authentication mechanism your application uses (basic auth, JWT, OAuth2, API
keys, etc.).

Rules for single URLs are safe to use, because every operation has one method and path. Anything else, such as
`/speedy/v1/User/x/$delete` or a `DELETE` without `$delete`, is answered with 400. There are two exceptions:

- A slash after the name of an entity is accepted, so write a rule for a whole entity with `/**`.
- `/speedy/v1/User/$metadata` returns the same as `/speedy/v1/$metadata`: the metadata of all entities. A rule that keeps
  it from some callers must cover both. Returning `false` from
  `isMetadataEndpointEnabled()` turns off both.

```java
.requestMatchers("/speedy/v1/Salary/**").hasRole("HR")
.requestMatchers(DELETE, "/speedy/v1/*/$delete").hasRole("ADMIN")
.requestMatchers("/speedy/v1/$metadata", "/speedy/v1/*/$metadata").hasRole("ADMIN")
```

A rule for `/speedy/v1/Salary/**` does not cover requests for other entities that link to `Salary`, for example with
`$expand`. For that, use a [policy](policy-authorization.md).

#### `@SpeedyAction` — Static Operation Gating

The `@SpeedyAction` annotation provides **static** per-entity and per-field operation gating enforced before
any policy is consulted:

```java

@SpeedyAction(ActionType.READ)  // field-level: returned by reads, ignored when a client sends it
@Column(name = "created_at")
private LocalDateTime createdAt;
```

- **Entity-level**: Place `@SpeedyAction` on the entity class to gate the entire entity.
- **Field-level**: Place it on a field to override or restrict access to that field.
- `ActionType.READ`, `CREATE`, `UPDATE`, `REPLACE`, `DELETE`, `ALL` control which operations are allowed. `UPDATE`
  controls `PATCH`; `REPLACE` controls `PUT`.
- This is a **static** check (the same rule for all users).

#### Per-User Access Control

For dynamic, request-scoped authorization, implement `ISpeedyConfiguration.authContextPerReq()`. Resolve the trusted
caller in your application, then use `PolicyBuilder` to return a `SpeedyAuthContext` carrying its `PolicyDocument` and
any variables used by row conditions. Speedy enforces permitted fields, row conditions, and create/update/delete
rules. The default is fail-closed: an empty optional becomes an empty deny-by-default policy, so return an explicit
`PolicyBuilder.allowByDefault().build()` for a request that should remain unrestricted.

See [Request-Scoped Authorization](policy-authorization.md) for the policy format, a Spring Security integration
example, and the precise read/query/write behavior.

# Open Api Integration

#### Speedy Documentation

Speedy comes with api documentation included

### Maven Dependency

The Speedy starter already contains the documentation support. It adds its own operations to the application's OpenAPI
document and leaves everything else in it alone. What is left to add is springdoc, which publishes the document and the
Swagger UI. Spring Boot 3 needs its `starter` artifact:

```xml
<dependency>
    <groupId>org.springdoc</groupId>
    <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
    <version>2.5.0</version>
</dependency>
```

create an open api customizer so that speedy can add api documentation.

```java
@Configuration
public class SpeedyConfig implements ISpeedyConfiguration {

    ...

    // org.springdoc.core.customizers.OpenApiCustomizer
    @Bean
    public OpenApiCustomizer customizer(SpeedyOpenApiCustomizer speedyOpenApiCustomizer) {
        return speedyOpenApiCustomizer::generate;
    }

    ...
}
```

speedy will generate the api docs of all the entity present in the spring project

These operations are documented for each entity:

- `POST /{Entity}/$create` to create resources
- `POST /{Entity}/$query` to filter, sort and page, see [QUERY Operations](query-operation.md)
- `POST /{Entity}/$aggregate` for counts, sums and averages per group, see [Aggregate Operations](aggregate-operation.md)
- `GET` by primary key, see [GET Operations](get-operation.md)
- `PATCH /{Entity}/$update` to update a resource, and `PUT` on the same path to replace it
- `DELETE /{Entity}/$delete` to delete by primary key

For an entity that is read-only, the operations that write are left out.

![](_media/open-api-1.png)

#### POST Api

use this api to create a resource in the speedy system. this api takes a list of resource, so you can create more than
one resource.

![](_media/open-api-2.png)

#### PUT Api

use this api to replace a resource by its primary key; `PATCH` on the same path updates only the fields it is sent. See
[PUT Operations](put-operation.md).

![](_media/open-api-3.png)

#### DELETE Api

bulk delete api to remove multiple resource.

![](_media/open-api-4.png)

#### GET By Id Api

use this api to get a single resource

![](_media/open-api-5.png)

#### GET Api

use this api to get multiple resources and filter them.

![](_media/open-api-6.png)
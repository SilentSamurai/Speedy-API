# Metrics

Speedy counts and times every request, separately for each entity, operation and status. Spring Boot's own
`http.server.requests` cannot do that: all entities share the URL pattern `/speedy/v1/{entity}/**` there.

Speedy records the numbers with [Micrometer](https://micrometer.io), so they go to whatever monitoring system your
application uses. Without Spring Boot Actuator in the application nothing is recorded.

## Set it up

For Prometheus, add two dependencies. Spring Boot manages their versions.

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-registry-prometheus</artifactId>
</dependency>
```

Then open the page that Prometheus reads:

```properties
management.endpoints.web.exposure.include=health,prometheus
```

`/actuator/prometheus` now shows the numbers. It lists the names of your entities, so do not make it public.

For another monitoring system, use its `micrometer-registry-...` dependency instead of the Prometheus one.

## What is recorded

`speedy.requests` is a timer. Prometheus shows it as a count, a total time in seconds and a recent maximum:

```
speedy_requests_seconds_count{entity="Product",error="none",operation="query",status="200"} 1520
speedy_requests_seconds_sum{entity="Product",error="none",operation="query",status="200"} 45.6
speedy_requests_seconds_max{entity="Product",error="none",operation="query",status="200"} 0.21
```

| Label       | Values                                                                                                            |
|-------------|-------------------------------------------------------------------------------------------------------------------|
| `entity`    | Name of the entity. `none` if the URL names no entity that exists, and for `/$metadata`                           |
| `operation` | `get`, `query`, `aggregate`, `create`, `update` (PATCH), `replace` (PUT), `delete`, `metadata`. `none` if unknown |
| `status`    | HTTP status of the response                                                                                       |
| `error`     | Class name of the exception behind a 5xx response, otherwise `none`                                               |

Requests that Speedy refuses are counted too, with their 4xx status. Those that Spring Security turns away before are
not. A request with several items counts once.

`speedy.requests.active` holds the requests that are running at the moment, by `entity` and `operation`.

If the application has tracing set up, each request also becomes a step of the trace, named for example
`speedy query Product`.

## Useful Prometheus queries

Requests per second for each entity:

```
sum by (entity) (rate(speedy_requests_seconds_count[5m]))
```

Average response time for each entity and operation:

```
sum by (entity, operation) (rate(speedy_requests_seconds_sum[5m]))
  / sum by (entity, operation) (rate(speedy_requests_seconds_count[5m]))
```

Share of requests that failed:

```
sum(rate(speedy_requests_seconds_count{status=~"5.."}[5m])) / sum(rate(speedy_requests_seconds_count[5m]))
```

For percentiles, let the application also record how the times are distributed:

```properties
management.metrics.distribution.percentiles-histogram.speedy.requests=true
```

The response time that 95 % of the requests stay under is then:

```
histogram_quantile(0.95, sum by (le, entity) (rate(speedy_requests_seconds_bucket[5m])))
```

This adds many series for each combination of labels, so switch it on only if you use it.

## Switch it off

```properties
management.metrics.enable.speedy.requests=false
```

## Without Spring Boot

Pass a `SpeedyRequestListener` to the constructor of `SpeedyFactory`. It is told when each request starts, and gets the
status and the exception when it is done:

```java
SpeedyRequestListener listener = (entity, operation) -> {
    long start = System.nanoTime();
    return (status, failure) -> report(entity, operation, status, System.nanoTime() - start);
};
new SpeedyFactory(configuration, configuration.getMaxRequestBodySize(), listener);
```

`entity` and `operation` are `null` where the metric says `none`.

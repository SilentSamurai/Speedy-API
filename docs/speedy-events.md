# Speedy Events

### Overview

attach events to be fired before different actions Insert, Update & Delete.

#### Events present

- PRE_INSERT
- PRE_UPDATE
- PRE_DELETE
- POST_INSERT
- POST_UPDATE
- POST_DELETE

### When they run

| Event    | When                                                                | Changes to the entity |
|----------|---------------------------------------------------------------------|-----------------------|
| `PRE_*`  | After authorization and before the transaction. Before validation, except for a delete | Are saved (insert, update) |
| `POST_*` | After the row was written, inside the transaction                   | Are ignored           |

An exception thrown by a handler rejects the whole request and nothing is saved. `UPDATE` events fire for both PATCH and
PUT.

Since validation runs after `PRE_INSERT` and `PRE_UPDATE`, a handler can fill in required fields. Authorization runs before them: with a
PUT, the caller needs permission for the nullable fields it omits, even if a handler would fill them in.

### Configuration

Register the handler in the Speedy configuration:

```java
@Configuration
public class SpeedyConfig implements ISpeedyConfiguration {

    @Autowired
    EntityEvents entityEvents;

    // ... the other methods, see Getting Started

    @Override
    public void register(ISpeedyRegistry registry) {
        registry.registerEventHandler(entityEvents);
    }
}
```

### Event Handlers

A handler method takes one parameter: the JPA entity, or a `SpeedyEntity` to see exactly which fields the request
contained.

```java
import com.github.silent.samurai.speedy.annotations.SpeedyEvent;
import com.github.silent.samurai.speedy.enums.SpeedyEventType;
import com.github.silent.samurai.speedy.interfaces.ISpeedyEventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class EntityEvents implements ISpeedyEventHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntityEvents.class);

    @SpeedyEvent(value = "User", eventType = {SpeedyEventType.PRE_INSERT})
    public void userInsert(User user) {
        user.setCreatedAt(LocalDateTime.now());
    }

    @SpeedyEvent(value = "User", eventType = {SpeedyEventType.PRE_UPDATE})
    public void userUpdate(User user) {
        user.setUpdatedAt(LocalDateTime.now());
    }

    @SpeedyEvent(value = "User", eventType = {SpeedyEventType.PRE_DELETE})
    public void userDelete(User user) {
        // Only the primary key is set here. Throw to prevent the deletion.
        LOGGER.info("User {} is about to be deleted", user.getId());
    }
}
```

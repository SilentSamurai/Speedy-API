package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.enums.SpeedyEndpoint;
import com.github.silent.samurai.speedy.enums.SpeedyHttpMethod;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.SpeedyConstants;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;

/// The path of a request behind the base path, and the only place that reads it.
///
/// Every operation has exactly one method and path, and {@link #operation} refuses the rest. An
/// application protects its data with rules for these URLs, so a second URL for an operation would be
/// a way around the rule for the first. There are two exceptions: a slash after the name of an entity,
/// and the metadata, which is there below each entity too.
///
/// @param entity what the path names as entity, whether or not it exists, or {@code null} for {@code /$metadata}
/// @param action everything behind the entity, empty if there is nothing
public record ResourcePath(String entity, String action) {

    private static final String METADATA = SpeedyEndpoint.METADATA.path();
    private static final String ENTITY = "/{Entity}";

    private static final Map<String, SpeedyRequestType> OPERATIONS = Map.of(
            "GET " + METADATA, SpeedyRequestType.METADATA,
            "GET " + ENTITY + METADATA, SpeedyRequestType.METADATA,
            "GET " + ENTITY, SpeedyRequestType.GET_LIST,
            "POST " + ENTITY + SpeedyEndpoint.QUERY.path(), SpeedyRequestType.QUERY,
            "POST " + ENTITY + SpeedyEndpoint.AGGREGATE.path(), SpeedyRequestType.AGGREGATE,
            "POST " + ENTITY + SpeedyEndpoint.CREATE.path(), SpeedyRequestType.CREATE,
            "PATCH " + ENTITY + SpeedyEndpoint.UPDATE.path(), SpeedyRequestType.UPDATE,
            "PUT " + ENTITY + SpeedyEndpoint.UPDATE.path(), SpeedyRequestType.REPLACE,
            "DELETE " + ENTITY + SpeedyEndpoint.DELETE.path(), SpeedyRequestType.DELETE);

    /// @param requestUri as it was sent: still encoded, with everything before the base path
    /// @throws IllegalArgumentException if the path is wrongly encoded
    public static ResourcePath of(String requestUri) {
        String path = pathOf(withoutBasePath(requestUri));
        if (decode(path).equals(METADATA)) {
            return new ResourcePath(null, "");
        }
        String names = path.startsWith("/") ? path.substring(1) : path;
        int entityEnd = names.indexOf('/');
        return entityEnd < 0
                ? new ResourcePath(decode(names), "")
                : new ResourcePath(decode(names.substring(0, entityEnd)), decode(names.substring(entityEnd + 1)));
    }

    /// @throws BadRequestException if there is no operation with this method and path
    public SpeedyRequestType operation(SpeedyHttpMethod method) throws BadRequestException {
        String address = method + " " + (entity == null ? METADATA : action.isEmpty() ? ENTITY : ENTITY + "/" + action);
        SpeedyRequestType operation = OPERATIONS.get(address);
        if (operation == null || (entity != null && entity.isEmpty())) {
            throw new BadRequestException("Unknown path for a " + method + " request; it must be "
                    + OPERATIONS.keySet().stream()
                    .filter(known -> known.startsWith(method + " "))
                    .map(known -> known.substring(known.indexOf('/')))
                    .sorted()
                    .collect(Collectors.joining(" or ")));
        }
        return operation;
    }

    /// Drops everything up to and including the base path, so also the context path of the application.
    /// Looks for it in the path only, as a filter value may contain the same text, and only once: a
    /// second one is not a base path.
    static String withoutBasePath(String uri) {
        int basePath = pathOf(uri).indexOf(SpeedyConstants.URI);
        return basePath >= 0 ? uri.substring(basePath + SpeedyConstants.URI.length()) : uri;
    }

    private static String pathOf(String uri) {
        int queryStart = uri.indexOf('?');
        return queryStart >= 0 ? uri.substring(0, queryStart) : uri;
    }

    private static String decode(String encoded) {
        return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }
}

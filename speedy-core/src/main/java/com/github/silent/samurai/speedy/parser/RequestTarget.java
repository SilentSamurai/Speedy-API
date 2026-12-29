package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.enums.SpeedyHttpMethod;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.handlers.OperationResolverHandler;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/// What a request is about, read from its method and path alone.
///
/// Unlike {@link SpeedyUriContext} it does not look at the parameters and never fails, so it can also
/// tell what a request was about that is refused.
///
/// @param entity    name of the entity, or {@code null} if the path names none of the metamodel. Never
///                  the text of the path itself, which a caller can make up
/// @param operation the operation, or {@code null} if there is none for this method and path
public record RequestTarget(String entity, SpeedyRequestType operation) {

    public static RequestTarget of(HttpServletRequest request, MetaModel metaModel) {
        List<String> path = path(request);
        if (path.isEmpty()) {
            return new RequestTarget(null, null);
        }
        String entity = path.get(0);
        return new RequestTarget(
                metaModel.hasEntityMetadata(entity) ? entity : null,
                operation(request.getMethod(), path.get(path.size() - 1)));
    }

    private static List<String> path(HttpServletRequest request) {
        try {
            return SpeedyUriComponents.parse(SpeedyUriContext.withoutBasePath(request.getRequestURI()))
                    .getPathSegments();
        } catch (IllegalArgumentException e) {
            return List.of(); // wrongly encoded, which parsing the URL reports to the caller
        }
    }

    private static SpeedyRequestType operation(String method, String actionSuffix) {
        try {
            return OperationResolverHandler.resolve(SpeedyHttpMethod.fromRequest(method), actionSuffix);
        } catch (BadRequestException e) {
            return null;
        }
    }
}

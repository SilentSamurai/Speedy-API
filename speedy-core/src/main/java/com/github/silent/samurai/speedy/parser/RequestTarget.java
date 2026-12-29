package com.github.silent.samurai.speedy.parser;

import com.github.silent.samurai.speedy.enums.SpeedyHttpMethod;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import jakarta.servlet.http.HttpServletRequest;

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
        ResourcePath path;
        try {
            path = ResourcePath.of(request.getRequestURI());
        } catch (IllegalArgumentException e) {
            return new RequestTarget(null, null); // wrongly encoded, which parsing the URL reports to the caller
        }
        boolean known = path.entity() != null && metaModel.hasEntityMetadata(path.entity());
        return new RequestTarget(known ? path.entity() : null, operation(request.getMethod(), path));
    }

    private static SpeedyRequestType operation(String method, ResourcePath path) {
        try {
            return path.operation(SpeedyHttpMethod.fromRequest(method));
        } catch (BadRequestException e) {
            return null;
        }
    }
}

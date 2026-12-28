package com.github.silent.samurai.speedy.interfaces.response;

import com.github.silent.samurai.speedy.exceptions.NotImplementedException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.models.*;
import jakarta.servlet.http.HttpServletResponse;

public interface IResponseSerializerV2 {

    String getContentType();

    void writeEntityList(SpeedyEntityResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException;

    void writeCount(SpeedyCountResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException;

    /// Writes the groups an {@code $aggregate} request calculated.
    default void writeAggregate(SpeedyAggregateResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException {
        throw new NotImplementedException("$aggregate is not supported for " + getContentType());
    }

    /// Writes a server-level error document (status + message). Not tied to any entity.
    void writeError(SpeedyErrorResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException;

    /// Writes the metamodel description document (the `$metadata` endpoint). Not tied to any entity.
    void writeMetadata(SpeedyMetadataResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException;

    default void write(SpeedyResponse response, HttpServletResponse httpResponse) throws SpeedyHttpException {
        switch (response.getType()) {
            case ENTITY_LIST:
                writeEntityList((SpeedyEntityResponse) response, httpResponse);
                break;
            case COUNT:
                writeCount((SpeedyCountResponse) response, httpResponse);
                break;
            case AGGREGATE:
                writeAggregate((SpeedyAggregateResponse) response, httpResponse);
                break;
            case ERROR:
                writeError((SpeedyErrorResponse) response, httpResponse);
                break;
            case METADATA:
                writeMetadata((SpeedyMetadataResponse) response, httpResponse);
                break;
            case NOT_MODIFIED:
                // Bodiless by definition (RFC 7232 §4.1) — commit status + headers directly,
                // the same way across every format, with no entity/token writer involved.
                httpResponse.setStatus(response.getStatus());
                response.getHeaders().forEach(httpResponse::setHeader);
                break;
        }
    }

}

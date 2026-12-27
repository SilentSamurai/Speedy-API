package com.github.silent.samurai.speedy.enums;

import com.github.silent.samurai.speedy.exceptions.BadRequestException;

/**
 * HTTP methods understood by the Speedy request engine.
 */
public enum SpeedyHttpMethod {
    GET,
    POST,
    PUT,
    PATCH,
    DELETE;

    /**
     * Resolves the method of an incoming request. {@code HEAD} is answered as {@code GET}: the
     * two differ only in the response body, which the servlet container leaves out by itself.
     *
     * @throws BadRequestException if Speedy does not serve the method
     */
    public static SpeedyHttpMethod fromRequest(String method) throws BadRequestException {
        return switch (method) {
            case "GET", "HEAD" -> GET;
            case "POST" -> POST;
            case "PUT" -> PUT;
            case "PATCH" -> PATCH;
            case "DELETE" -> DELETE;
            default -> throw new BadRequestException("Unsupported HTTP method: " + method);
        };
    }
}

package com.github.silent.samurai.speedy.client.internal;

import com.github.silent.samurai.speedy.enums.SpeedyEndpoint;


/**
 * Constructs API endpoint URLs from base URL, API path, entity name, and operation suffix.
 * Used by all builder classes to generate the correct REST endpoint.
 */
public class PathBuilder {

    private final String baseUrl;
    private final String apiPath;

    public PathBuilder(String baseUrl, String apiPath) {
        String url = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String path = apiPath.startsWith("/") ? apiPath : "/" + apiPath;
        if (!path.endsWith("/")) {
            path = path + "/";
        }
        this.baseUrl = url;
        this.apiPath = path;
    }

    public String entityPath(String entity) {
        return baseUrl + apiPath + entity;
    }

    public String createPath(String entity) {
        return entityPath(entity) + SpeedyEndpoint.CREATE.path();
    }

    public String updatePath(String entity) {
        return entityPath(entity) + SpeedyEndpoint.UPDATE.path();
    }

    public String deletePath(String entity) {
        return entityPath(entity) + SpeedyEndpoint.DELETE.path();
    }

    public String queryPath(String entity) {
        return entityPath(entity) + SpeedyEndpoint.QUERY.path();
    }

    public String aggregatePath(String entity) {
        return entityPath(entity) + SpeedyEndpoint.AGGREGATE.path();
    }

    public String countPath(String entity) {
        return entityPath(entity) + "/$count";
    }

    public String metadataPath() {
        return baseUrl + apiPath + SpeedyEndpoint.METADATA.suffix();
    }
}

package com.github.silent.samurai.speedy.models;

import com.github.silent.samurai.speedy.enums.SpeedyResponseType;
import com.github.silent.samurai.speedy.interfaces.query.PageInfo;
import com.github.silent.samurai.speedy.interfaces.response.SpeedyResponse;
import com.github.silent.samurai.speedy.models.aggregate.AggregateResult;

import java.util.Map;

/// The groups an {@code $aggregate} request calculated.
///
/// @param page the requested page
public record SpeedyAggregateResponse(AggregateResult result, PageInfo page) implements SpeedyResponse {

    @Override
    public SpeedyResponseType getType() {
        return SpeedyResponseType.AGGREGATE;
    }

    @Override
    public int getStatus() {
        return 200;
    }

    @Override
    public Map<String, String> getHeaders() {
        return Map.of();
    }
}

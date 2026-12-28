package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.interfaces.response.SpeedyResponse;
import com.github.silent.samurai.speedy.models.SpeedyAggregateResponse;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;

/// Runs an {@code $aggregate} request. There is no check afterwards: what a group was made from cannot be
/// told from its numbers, so {@link AggregatePolicyHandler} has to decide before.
public class AggregateHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        AggregateQuery query = (AggregateQuery) context.get(SpeedyBody.class);
        context.put(SpeedyResponse.class, new SpeedyAggregateResponse(
                context.get(QueryProcessor.class).aggregate(query), query.page()));
    }
}

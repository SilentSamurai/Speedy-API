package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.request.IRequestBodyParser;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;

/// Parses the body of an {@code $aggregate} request.
public class AggregateBodyParserHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        ISpeedyConfiguration configuration = context.get(ISpeedyConfiguration.class);
        context.put(SpeedyBody.class, context.get(IRequestBodyParser.class).parseAggregate(
                context.get(byte[].class),
                context.get(SpeedyUriContext.class).getParsedQuery().getFrom(),
                configuration.getMaxPageSize(),
                configuration.getDefaultPageSize()));
    }
}

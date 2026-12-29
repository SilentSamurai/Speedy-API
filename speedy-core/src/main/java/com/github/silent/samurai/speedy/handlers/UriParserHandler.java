package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.conversion.codec.ConversionContext;
import com.github.silent.samurai.speedy.conversion.registry.JavaTypeRegistry;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;
import jakarta.servlet.http.HttpServletRequest;

/// Hands the URI to {@link SpeedyUriContext} as it was sent. Nothing may be cut off here.
public class UriParserHandler implements com.github.silent.samurai.speedy.interfaces.Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        ISpeedyConfiguration configuration = context.get(ISpeedyConfiguration.class);

        SpeedyUriContext parser = SpeedyUriContext.builder()
                .metaModel(context.get(MetaModel.class))
                .requestURI(getRequestURI(context.get(HttpServletRequest.class)))
                .maxPageSize(configuration.getMaxPageSize())
                .defaultPageSize(configuration.getDefaultPageSize())
                .maxQueryStringLength(configuration.getMaxQueryStringLength())
                .maxFilterCount(configuration.getMaxFilterCount())
                .javaTypeRegistry(context.get(ConversionContext.class).get(JavaTypeRegistry.class))
                .build();
        parser.parse();

        context.put(parser);
    }

    private static String getRequestURI(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null ? request.getRequestURI() : request.getRequestURI() + "?" + query;
    }
}

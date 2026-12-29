package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.enums.SpeedyHttpMethod;
import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.parser.ResourcePath;
import com.github.silent.samurai.speedy.parser.SpeedyUriContext;

/// Determines the operation from the HTTP method and the path, and refuses a request that is none.
///
/// Sets SpeedyRequestType on the context for consumption by SpeedyFactory's dispatch switch.
///
/// @see ResourcePath#operation
public class OperationResolverHandler implements com.github.silent.samurai.speedy.interfaces.Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        ResourcePath path = context.get(SpeedyUriContext.class).getPath();
        context.put(path.operation(context.get(SpeedyHttpMethod.class)));
    }
}

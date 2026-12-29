package com.github.silent.samurai.speedy;

import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.interfaces.SpeedyRequestListener;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/// Reports every request to Micrometer, which counts and times it, and adds a step to the trace if the
/// application has tracing. Without Actuator the registry does nothing, and neither does this.
///
/// Every label has few possible values, because each new combination is stored as a series of its own.
/// Never add row keys, users or URLs.
@RequiredArgsConstructor
class ObservedRequests implements SpeedyRequestListener {

    static final String NAME = "speedy.requests";
    private static final String NONE = "none";

    private final ObservationRegistry registry;

    @Override
    public RunningRequest requestStarted(String entity, SpeedyRequestType operation) {
        String entityLabel = entity == null ? NONE : entity;
        String operationLabel = operationLabel(operation);
        Observation observation = Observation.createNotStarted(NAME, registry)
                .contextualName("speedy " + operationLabel + " " + entityLabel)
                .lowCardinalityKeyValue("entity", entityLabel)
                .lowCardinalityKeyValue("operation", operationLabel)
                .start();
        Observation.Scope scope = observation.openScope();
        return (status, failure) -> {
            scope.close();
            observation.lowCardinalityKeyValue("status", String.valueOf(status));
            if (failure != null && status >= 500) { // a refused request is no failure of the application
                observation.error(failure);
            }
            observation.stop();
        };
    }

    private static String operationLabel(SpeedyRequestType operation) {
        if (operation == null) {
            return NONE;
        }
        return operation == SpeedyRequestType.GET_LIST ? "get" : operation.name().toLowerCase(Locale.ROOT);
    }
}

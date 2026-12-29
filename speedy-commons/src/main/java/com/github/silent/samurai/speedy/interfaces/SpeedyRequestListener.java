package com.github.silent.samurai.speedy.interfaces;

import com.github.silent.samurai.speedy.enums.SpeedyRequestType;

/// Told when a request starts and when its response has been written, for metrics or an access log.
///
/// Both calls come from the thread that handles the request. A listener that throws is logged and
/// otherwise ignored: watching a request must not make it fail.
@FunctionalInterface
public interface SpeedyRequestListener {

    /// Listens to nothing.
    SpeedyRequestListener NONE = (entity, operation) -> (status, failure) -> {
    };

    /// Called before anything else happens, so also for a request that is refused later.
    ///
    /// @param entity    the entity in the URL, or {@code null} if it names none that Speedy knows
    /// @param operation what is asked for, or {@code null} if method and URL do not say
    /// @return called once, when the request is done
    RunningRequest requestStarted(String entity, SpeedyRequestType operation);

    @FunctionalInterface
    interface RunningRequest {

        /// @param status  the HTTP status of the response
        /// @param failure why the request was refused or failed, or {@code null} if it was not
        void finished(int status, Throwable failure);
    }
}

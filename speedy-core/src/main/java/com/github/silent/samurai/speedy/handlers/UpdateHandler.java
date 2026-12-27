package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.backend.ExpectedVersion;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.SpeedyUpdateBody;

/// Handles PATCH /{Entity}/$update requests: a *partial* update where only the fields
/// supplied in the pre-parsed {@link SpeedyUpdateBody} are written and omitted fields are
/// left untouched. Required-field enforcement is relaxed (supplied fields only).
///
/// @see AbstractUpdateHandler
/// @see ReplaceHandler
/// @see UpdateBodyParserHandler
public class UpdateHandler extends AbstractUpdateHandler {

    @Override
    protected SpeedyEntity persist(QueryProcessor queryProcessor, SpeedyEntityKey pk,
                                   SpeedyEntity entity) throws SpeedyHttpException {
        return queryProcessor.update(pk, entity);
    }

    @Override
    protected SpeedyEntity persist(QueryProcessor queryProcessor, SpeedyEntityKey pk,
                                   SpeedyEntity entity, ExpectedVersion expected) throws SpeedyHttpException {
        return queryProcessor.update(pk, entity, expected);
    }

    @Override
    protected String operationLabel() {
        return "Update";
    }

}

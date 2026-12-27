package com.github.silent.samurai.speedy.handlers;

import com.github.silent.samurai.speedy.context.SpeedyContext;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.helpers.MetadataUtil;
import com.github.silent.samurai.speedy.interfaces.Handler;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;
import com.github.silent.samurai.speedy.models.SpeedyCreateBody;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;

import java.util.ArrayList;
import java.util.List;

/// Rejects a $create request that supplies a primary key already present in the database — the
/// create-side counterpart of {@link ExistsInDbCheckHandler}. Entities without a complete key are
/// skipped, since their key is generated on insert.
///
/// Must run after the create policy checks: whether a key is taken is information about stored rows,
/// so only a caller who may create the entity gets to learn it.
public class AbsentInDbCheckHandler implements Handler {

    @Override
    public void process(SpeedyContext context) throws SpeedyHttpException {
        SpeedyCreateBody body = (SpeedyCreateBody) context.get(SpeedyBody.class);
        List<SpeedyEntityKey> suppliedKeys = new ArrayList<>();
        for (var entity : body.getEntities()) {
            if (MetadataUtil.isKeyCompleteInEntity(entity.getMetadata(), entity)) {
                suppliedKeys.add(SpeedyEntityUtil.toEntityKey(entity));
            }
        }
        // One batched lookup for the whole request rather than one per entity.
        if (!suppliedKeys.isEmpty()
                && !context.get(QueryProcessor.class).findExistingKeys(suppliedKeys).isEmpty()) {
            throw new BadRequestException("Entity already present.");
        }
    }
}

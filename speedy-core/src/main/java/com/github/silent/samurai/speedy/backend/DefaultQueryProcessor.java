package com.github.silent.samurai.speedy.backend;

import com.github.silent.samurai.speedy.exceptions.InternalServerError;
import com.github.silent.samurai.speedy.exceptions.NotFoundException;
import com.github.silent.samurai.speedy.exceptions.PreconditionFailedException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpRuntimeException;
import com.github.silent.samurai.speedy.helpers.MetadataUtil;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.backend.ExpectedVersion;
import com.github.silent.samurai.speedy.interfaces.backend.QueryProcessor;
import com.github.silent.samurai.speedy.interfaces.backend.SpeedyBackend;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryResult;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.AggregateResult;
import com.github.silent.samurai.speedy.utils.SpeedyEntityUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigInteger;
import java.util.*;

/// Format-agnostic {@link QueryProcessor}: owns CRUD orchestration (query execution, the
/// creation/delete refetch-by-primary-key loops, update, exists, transaction handling, and native
/// exception mapping) while delegating every backend-specific operation to a {@link SpeedyBackend}
/// port. The persistence-side mirror of
/// {@code com.github.silent.samurai.speedy.serialization.DefaultResponseSerializer}: the only
/// backend-specific piece is the {@link SpeedyBackend} port (which owns its own value conversion), so
/// a new backend reuses all the logic here.
public class DefaultQueryProcessor implements QueryProcessor {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultQueryProcessor.class);

    private final SpeedyBackend backend;
    private final RecordToSpeedy recordToSpeedy;
    private final SpeedyToRecord speedyToRecord;

    public DefaultQueryProcessor(SpeedyBackend backend) {
        this.backend = backend;
        this.recordToSpeedy = new RecordToSpeedy(backend);
        this.speedyToRecord = new SpeedyToRecord();
    }

    @Override
    public BigInteger executeCount(SpeedyQuery query) throws SpeedyHttpException {
        try {
            return backend.count(query);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public List<SpeedyEntity> executeMany(SpeedyQuery speedyQuery) throws SpeedyHttpException {
        try {
            return mapRows(backend.select(speedyQuery), speedyQuery);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public QueryResult executeManyWithCount(SpeedyQuery speedyQuery) throws SpeedyHttpException {
        try {
            BigInteger totalCount = backend.count(speedyQuery);
            List<SpeedyEntity> list = mapRows(backend.select(speedyQuery), speedyQuery);
            return new QueryResult(list, totalCount);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public AggregateResult aggregate(AggregateQuery query) throws SpeedyHttpException {
        try {
            return backend.aggregate(query);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public boolean exists(SpeedyEntityKey entityKey) throws SpeedyHttpException {
        try {
            return backend.existsByKey(entityKey);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public Optional<SpeedyEntity> fetchByKey(SpeedyEntityKey entityKey) throws SpeedyHttpException {
        try {
            List<SpeedyEntity> rows = backend.selectByKeys(List.of(entityKey));
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(recordToSpeedy.fromRow(rows.get(0), entityKey.getMetadata(), Set.of()));
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public Map<SpeedyValue, SpeedyEntity> fetchLinked(FieldMetadata association,
                                                      Collection<SpeedyValue> foreignKeys)
            throws SpeedyHttpException {
        try {
            return recordToSpeedy.linkedRows(association, foreignKeys);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public Set<SpeedyEntityKey> findExistingKeys(List<SpeedyEntityKey> keys) throws SpeedyHttpException {
        if (keys.isEmpty()) {
            return Set.of();
        }
        try {
            List<SpeedyEntity> rows = backend.selectByKeys(keys);
            Set<SpeedyEntityKey> existing = new HashSet<>(rows.size());
            for (SpeedyEntity row : rows) {
                existing.add(SpeedyEntityUtil.toEntityKey(
                        recordToSpeedy.fromRow(row, keys.get(0).getMetadata(), Set.of())));
            }
            return existing;
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public List<SpeedyEntity> create(List<SpeedyEntity> entities) throws SpeedyHttpException {
        try {
            if (entities.isEmpty()) {
                return new ArrayList<>();
            }

            for (SpeedyEntity entity : entities) {
                speedyToRecord.toInsertColumns(entity);
            }
            backend.insert(entities);

            // Which keys the database assigns is backend-neutral; the backend only owns the read-back
            // mechanism. Hold every backend to the contract here so a missed read-back fails loudly and
            // precisely instead of silently yielding an incomplete key (and a 200 with empty payload).
            for (SpeedyEntity entity : entities) {
                EntityMetadata entityMetadata = entity.getMetadata();
                // The backend skips an entity with no columns to insert (buildInsertStep == null); such an
                // entity has no row and no DB-generated key to read back, so don't hold it to the contract.
                boolean hasColumnToInsert = entityMetadata.getAllFields().stream().anyMatch(entity::has);
                if (!hasColumnToInsert) {
                    continue;
                }
                Optional<KeyFieldMetadata> missingKey =
                        MetadataUtil.findUnpopulatedDatabaseGeneratedKey(entityMetadata, entity);
                if (missingKey.isPresent()) {
                    throw new InternalServerError("Persistence backend did not return database-generated key '"
                            + missingKey.get().getOutputPropertyName() + "' after insert");
                }
            }

            List<SpeedyEntityKey> keys = new ArrayList<>(entities.size());
            for (SpeedyEntity entity : entities) {
                keys.add(SpeedyEntityUtil.toEntityKey(entity));
            }
            return refetchInKeyOrder(keys, entities.get(0).getMetadata());
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public SpeedyEntity update(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        try {
            // PATCH: only the supplied non-key fields are written; omitted fields are stripped.
            speedyToRecord.toUpdateColumns(entity);
            return writeAndRefetch(pk, entity);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public SpeedyEntity replace(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        try {
            // PUT: full replace — omitted nullable non-key columns are reset to null.
            speedyToRecord.toReplaceColumns(entity);
            return writeAndRefetch(pk, entity);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public SpeedyEntity update(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        try {
            speedyToRecord.toUpdateColumns(entity);
            return writeAndRefetch(pk, entity, expected);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public SpeedyEntity replace(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        try {
            speedyToRecord.toReplaceColumns(entity);
            return writeAndRefetch(pk, entity, expected);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    /// Writes the already-flattened entity by primary key and refetches the persisted row.
    /// Shared by {@link #update} (PATCH) and {@link #replace} (PUT); the only difference between
    /// them is which flatten (partial vs full-replace) runs before this.
    private SpeedyEntity writeAndRefetch(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        backend.update(pk, entity);
        return refetch(pk, entity);
    }

    private SpeedyEntity writeAndRefetch(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        if (!backend.updateIfVersion(pk, entity, expected)) {
            throw changedSinceChecked(pk);
        }
        return refetch(pk, entity);
    }

    /// The row passed the If-Match check but no longer carries that version: another request got in
    /// between. Same status and wording as a tag that was already stale when it arrived.
    private static PreconditionFailedException changedSinceChecked(SpeedyEntityKey pk) {
        return new PreconditionFailedException("If-Match precondition failed for " + pk.getMetadata().getName());
    }

    private SpeedyEntity refetch(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        List<SpeedyEntity> rows = backend.selectByKeys(List.of(pk));
        if (rows.isEmpty()) {
            throw new NotFoundException("Entity not found for PK: " + pk);
        }
        return recordToSpeedy.fromRow(rows.get(0), entity.getMetadata(), Set.of());
    }

    @Override
    public List<SpeedyEntity> delete(List<SpeedyEntityKey> pks) throws SpeedyHttpException {
        try {
            // Nothing to delete: never hand the backend an empty key set (no WHERE -> table-wipe risk).
            if (pks.isEmpty()) {
                return new ArrayList<>();
            }

            EntityMetadata entityMetadata = pks.get(0).getMetadata();
            // Deleting "by keys" with no key fields would produce no WHERE clause and wipe the table.
            // This safety invariant must hold for every backend, so enforce it here rather than relying
            // on each impl to re-implement the guard.
            if (entityMetadata.getKeyFields().isEmpty()) {
                LOGGER.warn("Refusing key-less delete for entity '{}' (no key fields)", entityMetadata.getName());
                return new ArrayList<>();
            }

            List<SpeedyEntity> entities = refetchInKeyOrder(pks, entityMetadata);
            backend.deleteByKeys(pks);
            return entities;
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public SpeedyEntity delete(SpeedyEntityKey pk, ExpectedVersion expected) throws SpeedyHttpException {
        try {
            // Read before deleting, since the deleted row is what the caller gets back. It cannot be
            // a different version from the one deleted: the delete itself insists on `expected`.
            List<SpeedyEntity> rows = refetchInKeyOrder(List.of(pk), pk.getMetadata());
            if (rows.isEmpty() || !backend.deleteIfVersion(pk, expected)) {
                throw changedSinceChecked(pk);
            }
            return rows.get(0);
        } catch (Exception e) {
            throw wrap("Invalid Request", e);
        }
    }

    @Override
    public void runInTransaction(Runnable block) {
        backend.runInTransaction(block);
    }

    /// Rebuilds the backend rows into {@link SpeedyEntity}s, preserving the backend's row order.
    /// Handed to the walker as one batch so each `$expand` level costs a single fetch for the whole
    /// result set rather than one per row.
    private List<SpeedyEntity> mapRows(List<SpeedyEntity> rows, SpeedyQuery query) throws SpeedyHttpException {
        return recordToSpeedy.fromRows(rows, query.getFrom(), query.getExpand());
    }

    /// Refetches rows for the given keys and returns the rebuilt entities in the same order as
    /// {@code keys}, dropping (and warning about) any key the backend did not return.
    private List<SpeedyEntity> refetchInKeyOrder(List<SpeedyEntityKey> keys, EntityMetadata entityMetadata)
            throws SpeedyHttpException {
        List<SpeedyEntity> rows = backend.selectByKeys(keys);
        Map<SpeedyEntityKey, SpeedyEntity> entityMap = new HashMap<>(rows.size());
        for (SpeedyEntity row : rows) {
            SpeedyEntity entity = recordToSpeedy.fromRow(row, entityMetadata, Set.of());
            entityMap.put(SpeedyEntityUtil.toEntityKey(entity), entity);
        }

        List<SpeedyEntity> ordered = new ArrayList<>(keys.size());
        for (SpeedyEntityKey key : keys) {
            SpeedyEntity entity = entityMap.get(key);
            if (entity != null) {
                ordered.add(entity);
            }
        }

        if (ordered.size() != keys.size()) {
            LOGGER.warn("selectByKeys returned {} results for {} keys for entity '{}'",
                    ordered.size(), keys.size(), entityMetadata.getName());
        }
        return ordered;
    }

    private SpeedyHttpException wrap(String message, Exception cause) {
        if (cause instanceof SpeedyHttpException she) {
            return she;
        }
        if (cause instanceof SpeedyHttpRuntimeException re) {
            return new SpeedyHttpException(re.getStatus(), re.getMessage(), re);
        }
        return backend.classify(cause).orElseGet(() -> new InternalServerError(message, cause));
    }
}

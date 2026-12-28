package com.github.silent.samurai.speedy.interfaces.backend;

import com.github.silent.samurai.speedy.exceptions.NotImplementedException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.QueryResult;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.AggregateResult;

import java.math.BigInteger;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface QueryProcessor {

    BigInteger executeCount(SpeedyQuery query) throws SpeedyHttpException;

    List<SpeedyEntity> executeMany(SpeedyQuery query) throws SpeedyHttpException;

    default QueryResult executeManyWithCount(SpeedyQuery query) throws SpeedyHttpException {
        List<SpeedyEntity> entities = executeMany(query);
        BigInteger totalCount = executeCount(query);
        return new QueryResult(entities, totalCount);
    }

    /// Calculates numbers over groups of rows; see {@link AggregateQuery}.
    default AggregateResult aggregate(AggregateQuery query) throws SpeedyHttpException {
        throw new NotImplementedException("$aggregate is not supported by this QueryProcessor");
    }

    boolean exists(SpeedyEntityKey entityKey) throws SpeedyHttpException;

    /// Fetches the current stored state for a single key, for conditional-request precondition
    /// checks (comparing a client's If-Match against the row's current ETag). Default throws;
    /// {@code DefaultQueryProcessor} provides the real implementation.
    default Optional<SpeedyEntity> fetchByKey(SpeedyEntityKey entityKey) throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "fetchByKey not supported by this QueryProcessor"
        );
    }

    /// Fetches the rows that {@code foreignKeys} of {@code association} point to, each under the
    /// foreign key that was asked for. A foreign key that points to no row is missing in the result.
    /// The values have the form {@code SpeedyEntityUtil.foreignKeyOf} gives them. Policy conditions on
    /// linked fields are decided on these rows. Default throws; {@code DefaultQueryProcessor} provides
    /// the real implementation.
    default Map<SpeedyValue, SpeedyEntity> fetchLinked(FieldMetadata association,
                                                       Collection<SpeedyValue> foreignKeys)
            throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "fetchLinked not supported by this QueryProcessor"
        );
    }

    /// Returns the subset of {@code keys} that already exist in the database.
    /// Default implementation probes each key individually; backends should override
    /// with a single batched query (e.g. {@code SELECT key FROM ... WHERE key IN (...)}).
    default Set<SpeedyEntityKey> findExistingKeys(List<SpeedyEntityKey> keys) throws SpeedyHttpException {
        Set<SpeedyEntityKey> existing = new HashSet<>();
        for (SpeedyEntityKey key : keys) {
            if (exists(key)) {
                existing.add(key);
            }
        }
        return existing;
    }

    List<SpeedyEntity> create(List<SpeedyEntity> entities) throws SpeedyHttpException;

    SpeedyEntity update(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException;

    /// Full-replace (PUT) counterpart of {@link #update}: the entity is the complete
    /// representation of the row, so omitted nullable non-key columns are reset to null.
    /// Default throws; {@code DefaultQueryProcessor} provides the real implementation.
    default SpeedyEntity replace(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "replace not supported by this QueryProcessor"
        );
    }

    List<SpeedyEntity> delete(List<SpeedyEntityKey> entityKeys) throws SpeedyHttpException;

    /// {@link #update(SpeedyEntityKey, SpeedyEntity)} guarded by {@code expected}: the version is
    /// compared as part of the write, and a row that no longer carries it is left untouched and
    /// reported as {@code PreconditionFailedException}. Default throws, like {@link #replace}.
    default SpeedyEntity update(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "conditional update not supported by this QueryProcessor"
        );
    }

    /// {@link #replace(SpeedyEntityKey, SpeedyEntity)} guarded by {@code expected}; see
    /// {@link #update(SpeedyEntityKey, SpeedyEntity, ExpectedVersion)}.
    default SpeedyEntity replace(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "conditional replace not supported by this QueryProcessor"
        );
    }

    /// Deletes a single row guarded by {@code expected} and returns it as it was; see
    /// {@link #update(SpeedyEntityKey, SpeedyEntity, ExpectedVersion)}.
    default SpeedyEntity delete(SpeedyEntityKey pk, ExpectedVersion expected) throws SpeedyHttpException {
        throw new UnsupportedOperationException(
                "conditional delete not supported by this QueryProcessor"
        );
    }

    default void runInTransaction(Runnable block) {
        throw new UnsupportedOperationException(
                "runInTransaction not supported by this QueryProcessor"
        );
    }

}

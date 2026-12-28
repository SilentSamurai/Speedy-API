package com.github.silent.samurai.speedy.jooq.impl.query;

import com.github.silent.samurai.speedy.dialects.SpeedyDialect;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.AssociationColumn;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.SpeedyValue;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.interfaces.backend.ExpectedVersion;
import com.github.silent.samurai.speedy.interfaces.backend.SpeedyBackend;
import com.github.silent.samurai.speedy.jooq.impl.conversion.TypeConverter;
import com.github.silent.samurai.speedy.jooq.impl.Dialects;
import com.github.silent.samurai.speedy.models.SpeedyCollection;
import com.github.silent.samurai.speedy.models.SpeedyEntity;
import com.github.silent.samurai.speedy.models.SpeedyEntityKey;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.AggregateResult;
import org.jooq.BatchBindStep;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.DeleteQuery;
import org.jooq.Field;
import org.jooq.InsertSetMoreStep;
import org.jooq.InsertSetStep;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.UpdateConditionStep;
import org.jooq.UpdateSetFirstStep;
import org.jooq.UpdateSetMoreStep;
import org.jooq.conf.RenderNameStyle;
import org.jooq.conf.RenderQuotedNames;
import org.jooq.conf.Settings;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

/// jOOQ implementation of the {@link SpeedyBackend} port. Owns the {@link DSLContext} and the
/// transactional context, and translates the shared walker's row/column operations into jOOQ
/// statements. This is the jOOQ-specific code that the format-agnostic
/// {@code DefaultQueryProcessor} drives — the persistence analogue of {@code JsonResponseWriter}.
public class JooqBackend implements SpeedyBackend {

    private final SQLDialect dialect;
    private final Settings settings = new Settings()
            .withRenderQuotedNames(RenderQuotedNames.ALWAYS)
            .withRenderNameStyle(RenderNameStyle.AS_IS);

    private final TypeConverter converter;
    private final DSLContext dslContext;
    private final ThreadLocal<DSLContext> transactionalDslContext = new ThreadLocal<>();

    public JooqBackend(DataSource dataSource, SpeedyDialect speedyDialect, TypeConverter converter) {
        this.dialect = JooqUtil.toJooqDialect(speedyDialect);
        this.dslContext = DSL.using(dataSource, dialect, settings);
        this.converter = converter;
    }

    private DSLContext dsl() {
        DSLContext tx = transactionalDslContext.get();
        return tx != null ? tx : dslContext;
    }

    // ---- RowReader ----

    @Override
    public List<SpeedyEntity> select(SpeedyQuery query) throws SpeedyHttpException {
        DSLContext dsl = dsl();
        JooqQueryBuilder qb = new JooqQueryBuilder(query, dsl, converter);
        Result<? extends Record> result = qb.executeQuery();
        return wrap(result, query.getFrom());
    }

    @Override
    public BigInteger count(SpeedyQuery query) throws SpeedyHttpException {
        JooqQueryBuilder qb = new JooqQueryBuilder(query, dsl(), converter);
        return qb.executeCountQuery();
    }

    @Override
    public AggregateResult aggregate(AggregateQuery query) throws SpeedyHttpException {
        return new JooqAggregateBuilder(query, dsl(), converter).execute();
    }

    @Override
    public List<SpeedyEntity> selectByKeys(List<SpeedyEntityKey> keys) throws SpeedyHttpException {
        if (keys.isEmpty()) {
            return List.of();
        }
        Result<Record> result = new JooqPkQueryBuilder(dsl(), dialect, converter).findByPrimaryKeys(keys);
        return wrap(result, keys.get(0).getMetadata());
    }

    @Override
    public boolean existsByKey(SpeedyEntityKey key) throws SpeedyHttpException {
        return new JooqPkQueryBuilder(dsl(), dialect, converter).existsByPrimaryKey(key);
    }

    @Override
    public List<SpeedyEntity> selectByFks(FieldMetadata association, List<SpeedyValue> fkValues) throws SpeedyHttpException {
        if (fkValues.isEmpty()) {
            return List.of();
        }
        // The FK is stored under the association field; re-encode each value (with the associated
        // field's type) to query the related table. A multi-column foreign key is stored as the
        // target's whole key, so each entry re-encodes to one value per key column.
        List<AssociationColumn> associationColumns = association.getAssociationColumns();
        List<List<Object>> fkColumnValues = new ArrayList<>(fkValues.size());
        for (SpeedyValue fk : fkValues) {
            List<Object> columnValues = new ArrayList<>(associationColumns.size());
            if (associationColumns.size() == 1) {
                columnValues.add(converter.toColumnType(fk, associationColumns.get(0).targetKeyField()));
            } else {
                SpeedyEntity key = fk.asObject();
                for (AssociationColumn column : associationColumns) {
                    columnValues.add(converter.toColumnType(key.get(column.targetKeyField()), column.targetKeyField()));
                }
            }
            fkColumnValues.add(columnValues);
        }
        Result<Record> result = new JooqToJooqSql(dsl()).findByFKs(association, fkColumnValues);
        return wrap(result, association.getAssociationMetadata());
    }

    // ---- RowWriter ----

    @Override
    public void insert(List<SpeedyEntity> entities) throws SpeedyHttpException {
        List<InsertSetMoreStep<Record>> batch = new ArrayList<>(entities.size());
        for (SpeedyEntity columns : entities) {
            InsertSetMoreStep<Record> step = buildInsertStep(columns);
            if (step == null) {
                // entity has no insertable columns
                continue;
            }
            List<KeyFieldMetadata> generatedKeys = generatedKeysToReadBack(columns);
            if (generatedKeys.isEmpty()) {
                // No DB-assigned key to read back, so it can ride along in a single batched round-trip.
                batch.add(step);
            } else {
                // Must read the generated key back onto this entity, which batch execution can't do.
                populateGeneratedKeys(step, columns, generatedKeys);
            }
        }
        executeInserts(batch);
    }

    /// Runs the inserts with bind variables, in order, batching consecutive rows that set the same
    /// columns.
    ///
    /// Handing jOOQ the statements as one batch would inline every value into the SQL, and jOOQ and
    /// most drivers quote the SQL of a failed statement in their exception, so one duplicate key
    /// would log whole rows. A row on its own is executed directly for the same reason: the Postgres
    /// driver spells out the bound values of a failed batch, but not of a single statement.
    private void executeInserts(List<InsertSetMoreStep<Record>> inserts) {
        int start = 0;
        while (start < inserts.size()) {
            InsertSetMoreStep<Record> first = inserts.get(start);
            String sql = first.getSQL();
            int end = start + 1;
            while (end < inserts.size() && inserts.get(end).getSQL().equals(sql)) {
                end++;
            }
            if (end - start == 1) {
                first.execute();
            } else {
                BatchBindStep rows = dsl().batch(first);
                for (InsertSetMoreStep<Record> insert : inserts.subList(start, end)) {
                    rows = rows.bind(insert.getBindValues().toArray());
                }
                rows.execute();
            }
            start = end;
        }
    }

    /// Builds the INSERT step for one entity's set entity, or {@code null} if it has none.
    private InsertSetMoreStep<Record> buildInsertStep(SpeedyEntity entity) {
        EntityMetadata entityMetadata = entity.getMetadata();
        InsertSetStep<Record> insertQuery = dsl().insertInto(JooqUtil.getTable(entityMetadata, dialect));
        InsertSetMoreStep<Record> step = null;
        for (FieldMetadata fieldMetadata : entityMetadata.getAllFields()) {
            if (!entity.has(fieldMetadata)) {
                continue;
            }
            for (ColumnAssignment assignment : columnAssignments(fieldMetadata, entity.get(fieldMetadata))) {
                step = (step == null
                        ? insertQuery.set(assignment.column(), assignment.value())
                        : step.set(assignment.column(), assignment.value()));
            }
        }
        return step;
    }

    /// Keys the database assigns that the entity doesn't already carry. Which keys the database
    /// assigns is a backend-neutral, metadata-driven decision ({@link KeyFieldMetadata#isDatabaseGenerated()}):
    /// app-generated keys (e.g. UUID) are produced before insert and written as a normal column, so
    /// they need no read-back — only DB-assigned keys (IDENTITY / AUTO_INCREMENT) do. Skipping
    /// already-present keys also avoids asking jOOQ to "return" a non-identity column, which MySQL's
    /// getGeneratedKeys emulation rejects with "Field '<pk>' does not exist".
    private List<KeyFieldMetadata> generatedKeysToReadBack(SpeedyEntity columns) {
        List<KeyFieldMetadata> generatedKeys = new ArrayList<>();
        for (KeyFieldMetadata keyField : columns.getMetadata().getKeyFields()) {
            if (keyField.isDatabaseGenerated() && !columns.has(keyField)) {
                generatedKeys.add(keyField);
            }
        }
        return generatedKeys;
    }

    /// Executes the insert and writes the database-assigned key(s) back onto {@code columns} so the
    /// caller can refetch the row by primary key. Postgres/H2 return the values via a native
    /// {@code RETURNING} clause. MySQL/MariaDB have no {@code RETURNING}: jOOQ would fall back to
    /// JDBC {@code getGeneratedKeys()}, which surfaces the value under a synthetic label (e.g.
    /// {@code GENERATED_KEY}) instead of the real column name, so a single identity is read with the
    /// canonical {@code LAST_INSERT_ID()} idiom instead.
    private void populateGeneratedKeys(InsertSetMoreStep<Record> step, SpeedyEntity columns,
                                       List<KeyFieldMetadata> generatedKeys) throws SpeedyHttpException {
        if (generatedKeys.size() == 1 && !supportsReturning()) {
            step.execute();
            KeyFieldMetadata kf = generatedKeys.get(0);
            Object value = dsl().lastID();
            columns.put(kf, converter.toSpeedyValue(value, JooqUtil.conversionField(kf)));
            return;
        }
        List<Field<?>> returningFields = new ArrayList<>(generatedKeys.size());
        for (KeyFieldMetadata kf : generatedKeys) {
            returningFields.add(JooqUtil.getColumn(kf, dialect));
        }
        Record result = step.returning(returningFields.toArray(new Field[0])).fetchOne();
        if (result == null) {
            return;
        }
        for (int i = 0; i < generatedKeys.size(); i++) {
            KeyFieldMetadata kf = generatedKeys.get(i);
            Object value = returnedValue(result, returningFields.get(i), i);
            if (value != null) {
                columns.put(kf, converter.toSpeedyValue(value, JooqUtil.conversionField(kf)));
            }
        }
    }

    /// Reads a generated-key value from a {@code RETURNING} record: by the requested field first,
    /// then positionally to tolerate dialects that surface generated keys under a synthetic label.
    private static Object returnedValue(Record result, Field<?> field, int index) {
        if (result.field(field) != null) {
            return result.get(field);
        }
        if (index < result.size()) {
            return result.get(index);
        }
        return null;
    }

    /// Whether the dialect supports a SQL {@code RETURNING}/{@code OUTPUT} clause for INSERT. MySQL
    /// and MariaDB don't, so generated keys are read via {@code LAST_INSERT_ID()} instead.
    private boolean supportsReturning() {
        return Dialects.forJooq(dialect).supportsReturning();
    }

    @Override
    public void update(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        UpdateConditionStep<Record> update = buildUpdate(pk, entity);
        if (update != null) {
            update.execute();
        }
    }

    @Override
    public boolean updateIfVersion(SpeedyEntityKey pk, SpeedyEntity entity, ExpectedVersion expected)
            throws SpeedyHttpException {
        UpdateConditionStep<Record> update = buildUpdate(pk, entity);
        if (update == null) {
            // Nothing to write, so nothing to overwrite; still report whether the version holds.
            return dsl().fetchExists(JooqUtil.getTable(pk.getMetadata(), dialect),
                    new JooqPkQueryBuilder(dsl(), dialect, converter).pkCondition(pk).and(versionCondition(expected)));
        }
        return update.and(versionCondition(expected)).execute() == 1;
    }

    /// Compared in the same dialect-aware form as a key, so the value read back from the row matches
    /// the row it came from even where the stored form is not canonical.
    private Condition versionCondition(ExpectedVersion expected) throws SpeedyHttpException {
        FieldMetadata field = expected.field();
        return JooqUtil.getComparableColumn(field, dialect).eq(converter.toColumnType(expected.value(), field));
    }

    /// Builds the UPDATE of one row by primary key, or {@code null} if the entity sets no column.
    private UpdateConditionStep<Record> buildUpdate(SpeedyEntityKey pk, SpeedyEntity entity) throws SpeedyHttpException {
        EntityMetadata entityMetadata = entity.getMetadata();
        UpdateSetFirstStep<Record> updateQuery = dsl().update(JooqUtil.getTable(entityMetadata, dialect));
        UpdateSetMoreStep<Record> step = null;
        for (FieldMetadata fieldMetadata : entityMetadata.getAllFields()) {
            if (!entity.has(fieldMetadata)) {
                continue;
            }
            for (ColumnAssignment assignment : columnAssignments(fieldMetadata, entity.get(fieldMetadata))) {
                step = (step == null
                        ? updateQuery.set(assignment.column(), assignment.value())
                        : step.set(assignment.column(), assignment.value()));
            }
        }
        if (step == null) {
            return null;
        }
        // The shared key condition, so an UPDATE addresses exactly the rows a SELECT by the same key finds.
        return step.where(new JooqPkQueryBuilder(dsl(), dialect, converter).pkCondition(pk));
    }

    @Override
    public void deleteByKeys(List<SpeedyEntityKey> keys) throws SpeedyHttpException {
        if (keys.isEmpty()) {
            return;
        }
        EntityMetadata entityMetadata = keys.get(0).getMetadata();
        // No key fields mean no safe WHERE — never emit an unconditional DELETE.
        if (entityMetadata.getKeyFields().isEmpty()) {
            return;
        }
        DeleteQuery<Record> deleteQuery = dsl().deleteQuery(JooqUtil.getTable(entityMetadata, dialect));
        deleteQuery.addConditions(new JooqPkQueryBuilder(dsl(), dialect, converter).keysCondition(keys));
        deleteQuery.execute();
    }

    @Override
    public boolean deleteIfVersion(SpeedyEntityKey key, ExpectedVersion expected) throws SpeedyHttpException {
        return dsl().deleteFrom(JooqUtil.getTable(key.getMetadata(), dialect))
                .where(new JooqPkQueryBuilder(dsl(), dialect, converter).pkCondition(key))
                .and(versionCondition(expected))
                .execute() == 1;
    }

    // ---- BackendSession ----

    @Override
    public void runInTransaction(Runnable block) {
        dslContext.transaction(conf -> {
            transactionalDslContext.set(conf.dsl());
            try {
                block.run();
            } finally {
                transactionalDslContext.remove();
            }
        });
    }

    @Override
    public Optional<SpeedyHttpException> classify(Exception cause) {
        if (!(cause instanceof DataAccessException dae)) {
            return Optional.empty();
        }
        // The whole chain, not just the first link: a batched write wraps the driver's exception in a
        // BatchUpdateException, and it is the inner one that carries the code.
        for (Throwable t = dae.getCause(); t != null; t = t.getCause()) {
            if (!(t instanceof SQLException sqle)) {
                continue;
            }
            String state = sqle.getSQLState();
            // 23xxx = integrity-constraint violation, 22xxx = data exception (bad client input).
            if (state != null && (state.startsWith("23") || state.startsWith("22"))) {
                return Optional.of(new BadRequestException("Invalid Request", dae));
            }
            // Drivers that report those same conditions under a non-standard state are recognised by
            // their own numeric codes, which each dialect owns.
            if (Dialects.forJooq(dialect).isClientErrorCode(sqle.getErrorCode())) {
                return Optional.of(new BadRequestException("Invalid Request", dae));
            }
        }
        return Optional.empty();
    }

    /// Converts a column's {@link SpeedyValue} to its JDBC column type. For an association field the
    /// stored value is the foreign key, whose type is described by the associated field's metadata —
    /// the same special-case {@link JooqUtil#getColumn} applies when typing the FK column.
    private Object toColumnValue(FieldMetadata field, SpeedyValue value) {
        // The converter is dialect-aware, so the encoded value is already dialect-correct.
        return converter.toColumnType(value, JooqUtil.conversionField(field));
    }

    private List<SpeedyEntity> wrap(Result<? extends Record> result, EntityMetadata entityMetadata) throws SpeedyHttpException {
        List<SpeedyEntity> rows = new ArrayList<>(result.size());
        for (Record record : result) {
            rows.add(toFlatEntity(record, entityMetadata));
        }
        return rows;
    }

    /// Decodes a jOOQ {@link Record} into a *flat* {@link SpeedyEntity}: every readable column becomes
    /// a {@link SpeedyValue} (this is where value decoding — the leaf codec — lives), with each
    /// association field carrying its foreign-key value (decoded with the associated field's type).
    /// Columns absent from the record (not selected, or SQL {@code NULL}) are left unset; the shared
    /// {@code RecordToSpeedy} walker then resolves associations into nested entities or keys.
    private SpeedyEntity toFlatEntity(Record record, EntityMetadata entityMetadata) throws SpeedyHttpException {
        SpeedyEntity row = new SpeedyEntity(entityMetadata);
        for (FieldMetadata field : entityMetadata.getAllFields()) {
            if (field.isCompositeAssociation()) {
                readCompositeForeignKey(record, row, field);
                continue;
            }
            Optional<Object> raw = JooqUtil.getValueFromRecord(record, field, dialect);
            if (raw.isEmpty()) {
                continue;
            }
            Object value = raw.get();
            // For an association field the stored value is the foreign key, decoded with the associated
            // field's type — the same special-case JooqUtil.getColumn applies when typing the FK column.
            FieldMetadata conversionField = JooqUtil.conversionField(field);
            if (field.isCollection() && !field.isAssociation()) {
                // jOOQ sometimes promotes scalar types (int -> decimal and vice-versa); the converter normalises.
                Collection<?> items = (Collection<?>) value;
                List<SpeedyValue> list = new LinkedList<>();
                for (Object item : items) {
                    list.add(converter.toSpeedyValue(item, conversionField));
                }
                row.put(field, new SpeedyCollection(list));
            } else {
                row.put(field, converter.toSpeedyValue(value, conversionField));
            }
        }
        return row;
    }

    /// Decodes the several columns of a multi-column foreign key into the target's
    /// {@link SpeedyEntityKey}, which is what the flat row stores under the association field (the
    /// analogue of the single FK scalar). Left unset unless every column is readable and non-NULL —
    /// a half-populated key identifies no target row.
    private void readCompositeForeignKey(Record record, SpeedyEntity row, FieldMetadata association)
            throws SpeedyHttpException {
        List<AssociationColumn> associationColumns = association.getAssociationColumns();
        List<Field<Object>> columns = JooqUtil.getColumns(association, dialect);
        SpeedyEntityKey key = new SpeedyEntityKey(association.getAssociationMetadata());
        for (int i = 0; i < associationColumns.size(); i++) {
            Optional<Object> raw = JooqUtil.getValueFromRecord(record, columns.get(i));
            if (raw.isEmpty()) {
                return;
            }
            FieldMetadata targetKeyField = associationColumns.get(i).targetKeyField();
            key.put(targetKeyField, converter.toSpeedyValue(raw.get(), targetKeyField));
        }
        row.put(association, key);
    }

    /// One column of a write, already encoded to its JDBC type.
    private record ColumnAssignment(Field<Object> column, Object value) {
    }

    /// The columns one entity field contributes to an INSERT or UPDATE. A plain field or
    /// single-column foreign key contributes one; a multi-column foreign key contributes one per
    /// column, unpacked from the target key the flat entity stores under the association field —
    /// or all-NULL when the association itself is being cleared.
    private List<ColumnAssignment> columnAssignments(FieldMetadata fieldMetadata, SpeedyValue value) {
        List<Field<Object>> columns = JooqUtil.getColumns(fieldMetadata, dialect);
        if (columns.size() == 1) {
            return List.of(new ColumnAssignment(columns.get(0), toColumnValue(fieldMetadata, value)));
        }
        List<AssociationColumn> associationColumns = fieldMetadata.getAssociationColumns();
        boolean clearing = value == null || value.isNull() || !value.isObject();
        SpeedyEntity key = clearing ? null : value.asObject();
        List<ColumnAssignment> assignments = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            FieldMetadata targetKeyField = associationColumns.get(i).targetKeyField();
            Object columnValue = clearing
                    ? null
                    : converter.toColumnType(key.get(targetKeyField), targetKeyField);
            assignments.add(new ColumnAssignment(columns.get(i), columnValue));
        }
        return assignments;
    }
}

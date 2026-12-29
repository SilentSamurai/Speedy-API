package com.github.silent.samurai.speedy.jooq.impl.query;

import com.github.silent.samurai.speedy.enums.OrderByOperator;
import com.github.silent.samurai.speedy.exceptions.BadRequestException;
import com.github.silent.samurai.speedy.exceptions.NotFoundException;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.FieldMetadata;
import com.github.silent.samurai.speedy.interfaces.metadata.KeyFieldMetadata;
import com.github.silent.samurai.speedy.interfaces.query.OrderBy;
import com.github.silent.samurai.speedy.interfaces.query.PageInfo;
import com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery;
import com.github.silent.samurai.speedy.jooq.impl.conversion.TypeConverter;

import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigInteger;
import java.util.*;


/// Builds the statement for a {@link SpeedyQuery}: field selection, ordering and pagination. The
/// conditions and the JOINs for associations come from {@link JooqConditions}.
public class JooqQueryBuilder {

    private static final Logger LOGGER = LoggerFactory.getLogger(JooqQueryBuilder.class);

    final SpeedyQuery speedyQuery;
    final EntityMetadata entityMetadata;
    final DSLContext dslContext;
    final SQLDialect dialect;
    private final JooqConditions conditions;
    SelectJoinStep<? extends Record> query;

    public JooqQueryBuilder(SpeedyQuery speedyQuery, DSLContext dslContext, TypeConverter converter) {
        this.speedyQuery = speedyQuery;
        this.entityMetadata = speedyQuery.getFrom();
        this.dslContext = dslContext;
        this.dialect = dslContext.dialect();
        this.conditions = new JooqConditions(dialect, converter);
    }

    void captureOrderBy() throws SpeedyHttpException {
        for (OrderBy orderBy : speedyQuery.getOrderByList()) {
            OrderByOperator operator = orderBy.getOperator();
            // Ordering by a multi-column foreign key orders by its columns in key order, the same
            // lexicographic order the target's own composite key sorts in.
            for (Field<?> field : conditions.getSortPaths(orderBy.getField())) {
                if (operator == OrderByOperator.ASC) {
                    query.orderBy(field.asc());
                }
                if (operator == OrderByOperator.DESC) {
                    query.orderBy(field.desc());
                }
            }
        }
    }

    private void addPageInfo() throws BadRequestException {
        PageInfo pageInfo = speedyQuery.getPageInfo();
        int pageSize = pageInfo.getPageSize();
        int pageNumber = pageInfo.getPageNo();
        long offset = (long) (pageNumber) * pageSize;
        query.limit(offset, pageSize);
    }

    void prepareQuery() throws SpeedyHttpException {
        Set<String> selectFields = speedyQuery.getSelect();
        if (selectFields != null && !selectFields.isEmpty()) {
            boolean hasValidUserField = false;
            for (String fieldName : selectFields) {
                try {
                    FieldMetadata field = entityMetadata.getField(fieldName);
                    if (field.getDbColumnName() != null && !(field.isAssociation() && field.isCollection())) {
                        hasValidUserField = true;
                        break;
                    }
                } catch (NotFoundException ignored) {
                }
            }
            if (!hasValidUserField) {
                this.query = this.dslContext.select(JooqUtil.getAllColumns(speedyQuery.getFrom(), dialect))
                        .from(JooqUtil.getTable(speedyQuery.getFrom(), dialect));
            } else {
                Set<FieldMetadata> addedFields = new LinkedHashSet<>();
                for (KeyFieldMetadata keyField : entityMetadata.getKeyFields()) {
                    if (keyField.getDbColumnName() != null) {
                        addedFields.add(keyField);
                    }
                }
                for (String fieldName : selectFields) {
                    try {
                        FieldMetadata field = entityMetadata.getField(fieldName);
                        if (field.getDbColumnName() == null) continue;
                        if (field.isAssociation() && field.isCollection()) continue;
                        addedFields.add(field);
                    } catch (NotFoundException ignored) {
                    }
                }
                List<Field<?>> fields = new ArrayList<>(addedFields.size());
                for (FieldMetadata fm : addedFields) {
                    // A multi-column foreign key needs every one of its columns selected, or the
                    // association resolves to a partial key.
                    fields.addAll(JooqUtil.getColumns(fm, dialect));
                }
                this.query = this.dslContext.select(fields)
                        .from(JooqUtil.getTable(speedyQuery.getFrom(), dialect));
            }
        } else {
            // No $select: every column, still typed from the metamodel rather than left to jOOQ's
            // JDBC-metadata guess (see JooqUtil.getAllColumns).
            this.query = this.dslContext.select(JooqUtil.getAllColumns(speedyQuery.getFrom(), dialect))
                    .from(JooqUtil.getTable(speedyQuery.getFrom(), dialect));
        }
        if (Objects.nonNull(speedyQuery.getWhere())) {
            query.where(conditions.predicate(this.speedyQuery.getWhere()));
        }
        captureOrderBy();
        addPageInfo();
        conditions.joinTo(query);
        LOGGER.debug("SQL Query: {} ", query.toString());
    }

    public Result<? extends Record> executeQuery() throws SpeedyHttpException {
        prepareQuery();
        return query.fetch();
    }


    public BigInteger executeCountQuery() throws SpeedyHttpException {
        this.query = this.dslContext.select(DSL.count())
                .from(JooqUtil.getTable(speedyQuery.getFrom(), dialect));
        if (Objects.nonNull(speedyQuery.getWhere())) {
            query.where(conditions.predicate(this.speedyQuery.getWhere()));
            conditions.joinTo(query);
        }
        LOGGER.debug("SQL Count Query: {} ", query.toString());
        return query.fetchOne(0, BigInteger.class);
    }

}

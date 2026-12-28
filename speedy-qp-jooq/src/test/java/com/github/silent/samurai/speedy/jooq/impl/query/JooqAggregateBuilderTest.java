package com.github.silent.samurai.speedy.jooq.impl.query;

import com.github.silent.samurai.speedy.enums.AggregateFunction;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.ConditionOperator;
import com.github.silent.samurai.speedy.enums.DateUnit;
import com.github.silent.samurai.speedy.enums.OrderByOperator;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.jooq.impl.conversion.TypeConverter;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.metadata.MetadataBuilder;
import com.github.silent.samurai.speedy.models.PageInfoImpl;
import com.github.silent.samurai.speedy.models.aggregate.Aggregate;
import com.github.silent.samurai.speedy.models.aggregate.AggregateQuery;
import com.github.silent.samurai.speedy.models.aggregate.AggregateRow;
import com.github.silent.samurai.speedy.models.aggregate.GroupField;
import com.github.silent.samurai.speedy.models.aggregate.HavingCondition;
import com.github.silent.samurai.speedy.models.aggregate.SortKey;
import com.github.silent.samurai.speedy.models.conditions.BooleanConditionImpl;
import com.github.silent.samurai.speedy.parser.ConditionFactory;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.conf.ParamType;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The SQL for the databases that need a server, which the other tests of a normal build do not have.
class JooqAggregateBuilderTest {

    private EntityMetadata orders;
    private ConditionFactory fields;

    @BeforeEach
    void createMetadata() throws Exception {
        MetaModelBuilder builder = MetadataBuilder.builder();
        EntityBuilder category = builder.entity("Category").dbTableName("category");
        category.keyField("id", "id", ColumnType.VARCHAR);
        category.field("name", "name", ColumnType.VARCHAR);
        EntityBuilder order = builder.entity("Order").dbTableName("order");
        order.keyField("id", "id", ColumnType.VARCHAR);
        order.field("name", "name", ColumnType.VARCHAR);
        order.field("amount", "amount", ColumnType.DECIMAL);
        order.field("pieces", "pieces", ColumnType.INTEGER);
        order.field("at", "at", ColumnType.TIMESTAMP);
        order.field("day", "day", ColumnType.DATE);
        order.field("sentAt", "sent_at", ColumnType.TIMESTAMP_WITH_ZONE);
        order.field("category", "category_id", ColumnType.VARCHAR).associateWith(category.keyFields().iterator().next());
        orders = builder.build().findEntityMetadata("Order");
        fields = new ConditionFactory(orders);
    }

    @Test
    void groupsSortsAndPagesByTheNamesOfTheColumns() throws Exception {
        AggregateQuery query = query(
                List.of(new GroupField(fields.createQueryField("category.name"), null),
                        new GroupField(fields.createQueryField("name"), null)),
                List.of(new Aggregate("total", AggregateFunction.SUM, fields.createQueryField("amount")),
                        new Aggregate("n", AggregateFunction.COUNT, null)),
                new HavingCondition.Compare("n", ConditionOperator.GT, new BigDecimal("2.5")),
                List.of(new SortKey("total", OrderByOperator.DESC)));

        assertEquals("select \"Category_1\".\"name\" as \"g0\", \"order\".\"name\" as \"g1\", sum(\"order\".\"amount\") as \"a0\", "
                        + "count(*) as \"a1\" from \"order\" left outer join \"category\" as \"Category_1\" "
                        + "on \"order\".\"category_id\" = \"Category_1\".\"id\" "
                        + "group by \"Category_1\".\"name\", \"order\".\"name\" having count(*) > 2.5 "
                        + "order by \"a0\" desc, \"g0\" asc, \"g1\" asc offset 40 rows fetch next 20 rows only",
                sql(query, SQLDialect.POSTGRES));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "HOUR    | date_format(X, '%Y-%m-%d %H:00:00')",
            "DAY     | date(X)",
            "WEEK    | date_sub(date(X), interval weekday(X) day)",
            "MONTH   | date_format(X, '%Y-%m-01')",
            "QUARTER | date_add(makedate(year(X), 1), interval quarter(X) - 1 quarter)",
            "YEAR    | makedate(year(X), 1)"
    })
    void cutsDatesOnMySql(DateUnit unit, String expression) throws Exception {
        assertCut("at", unit, SQLDialect.MYSQL, "cast(" + expression.replace("X", "`order`.`at`") + " as datetime)");
        // Stored as the local time in UTC there.
        assertCut("sentAt", unit, SQLDialect.MARIADB, "cast(" + expression.replace("X", "`order`.`sent_at`") + " as datetime)");
        assertCut("day", unit, SQLDialect.MYSQL, "cast(" + expression.replace("X", "`order`.`day`") + " as date)");
    }

    @ParameterizedTest
    @EnumSource(DateUnit.class)
    void cutsDatesOnPostgres(DateUnit unit) throws Exception {
        String cut = "date_trunc('" + unit.wireName() + "', ";
        assertCut("at", unit, SQLDialect.POSTGRES, cut + "\"order\".\"at\")");
        assertCut("day", unit, SQLDialect.POSTGRES, "cast(" + cut + "cast(\"order\".\"day\" as timestamp)) as date)");
        // Whatever the time zone of the session is.
        assertCut("sentAt", unit, SQLDialect.POSTGRES,
                cut + "(\"order\".\"sent_at\" at time zone 'UTC')) at time zone 'UTC'");
    }

    /// A parameter would make the two different: {@code date_trunc($1, at)} and {@code date_trunc($2, at)}.
    private void assertCut(String field, DateUnit unit, SQLDialect dialect, String expression) throws Exception {
        AggregateQuery query = query(List.of(new GroupField(fields.createQueryField(field), unit)),
                List.of(new Aggregate("n", AggregateFunction.COUNT, null)), null, List.of());
        String sql = new JooqAggregateBuilder(query, DSL.using(dialect), TypeConverter.defaults(dialect)).pageStatement().getSQL();

        assertTrue(sql.startsWith("select " + expression + " as "), sql);
        assertTrue(sql.contains(" group by " + expression + " order by "), sql);
    }

    /// Postgres returns a timestamp in the time zone of the session. The period was cut in UTC, and in
    /// another zone its start would not look like one.
    @Test
    void thePeriodOfADateWithATimeZoneStartsInUtc() throws Exception {
        AggregateQuery query = query(List.of(new GroupField(fields.createQueryField("sentAt"), DateUnit.MONTH)),
                List.of(new Aggregate("n", AggregateFunction.COUNT, null)), null, List.of());
        Field<OffsetDateTime> start = DSL.field(DSL.name("g0"), OffsetDateTime.class);
        Field<Integer> count = DSL.field(DSL.name("a0"), Integer.class);
        DSLContext rows = DSL.using(SQLDialect.POSTGRES);
        Result<Record2<OffsetDateTime, Integer>> result = rows.newResult(start, count);
        result.add(rows.newRecord(start, count).values(OffsetDateTime.parse("2026-07-31T19:00:00-05:00"), 3));
        DSLContext session = DSL.using(new MockConnection(statement -> new MockResult[]{new MockResult(1, result)}),
                SQLDialect.POSTGRES);

        AggregateRow row = new JooqAggregateBuilder(query, session, TypeConverter.defaults(SQLDialect.POSTGRES))
                .execute().rows().get(0);

        assertEquals("2026-08-01T00:00Z", row.group().get("sentAt").asZonedDateTime().toString());
        assertEquals(new BigDecimal("3"), row.totals().get("n"));
    }

    @Test
    void averagesIntegersAsFloatingPointNumbers() throws Exception {
        for (SQLDialect dialect : List.of(SQLDialect.POSTGRES, SQLDialect.MYSQL, SQLDialect.HSQLDB)) {
            String sql = sql(query(List.of(), List.of(new Aggregate("n", AggregateFunction.AVG, fields.createQueryField("pieces"))),
                    null, List.of()), dialect);
            assertTrue(sql.toLowerCase().replaceAll("[\"`]", "").contains("avg((order.pieces * 1e0))"), sql);
        }
    }

    private AggregateQuery query(List<GroupField> groupBy, List<Aggregate> aggregates, HavingCondition having,
                                 List<SortKey> orderBy) {
        PageInfoImpl page = new PageInfoImpl();
        page.setPageNo(2);
        page.setPageSize(20);
        return new AggregateQuery(orders, new BooleanConditionImpl(ConditionOperator.AND), groupBy, aggregates, having,
                orderBy, page);
    }

    private static String sql(AggregateQuery query, SQLDialect dialect) throws Exception {
        return new JooqAggregateBuilder(query, DSL.using(dialect), TypeConverter.defaults(dialect))
                .pageStatement().getSQL(ParamType.INLINED);
    }
}

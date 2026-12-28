package com.github.silent.samurai.speedy.jooq.impl.dialect;

import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.enums.DateUnit;

import java.util.Map;

/// HSQLDB dialect strategy. Identifiers fold to upper case (inherited), and two column types are
/// stored differently from the ANSI defaults — both because of the DDL Hibernate emits for HSQLDB
/// rather than because HSQLDB lacks the type:
/// - a `ZonedDateTime` field becomes a bare `timestamp(6)`, so the instant is carried as UTC local time
/// - a `java.util.UUID` field becomes `binary(16)`, so the value is carried as its raw bytes
public final class HsqldbDialect extends UpperCaseIdentifierDialect {

    public HsqldbDialect() {
        super(Map.of(
                ColumnType.TIMESTAMP_WITH_ZONE, ColumnStorage.ZONED_AS_LOCAL_UTC,
                ColumnType.UUID, ColumnStorage.UUID_AS_BINARY_16
        ));
    }

    @Override
    protected String timestampTruncation(DateUnit unit) {
        return switch (unit) {
            case HOUR -> "trunc({0}, 'HH')";
            case DAY -> "trunc({0}, 'DD')";
            case WEEK -> "trunc({0}, 'IW')";
            case MONTH -> "trunc({0}, 'MM')";
            case QUARTER -> "dateadd('month', -mod(month({0}) - 1, 3), trunc({0}, 'MM'))";
            case YEAR -> "trunc({0}, 'YYYY')";
        };
    }
}

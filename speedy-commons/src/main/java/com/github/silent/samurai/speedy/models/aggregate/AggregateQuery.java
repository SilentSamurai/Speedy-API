package com.github.silent.samurai.speedy.models.aggregate;

import com.github.silent.samurai.speedy.enums.SpeedyRequestType;
import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.query.BooleanCondition;
import com.github.silent.samurai.speedy.interfaces.query.PageInfo;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;

import java.util.List;

/// An {@code $aggregate} request: numbers calculated over groups of rows.
///
/// Kept apart from {@link com.github.silent.samurai.speedy.interfaces.query.SpeedyQuery}, which returns
/// rows: {@code $select} and {@code $expand} mean nothing for a group, and a group has no key.
///
/// @param where      which rows to look at
/// @param groupBy    one group for each combination of values that occurs in these fields; if empty, all
///                   rows form one group
/// @param aggregates what to calculate for each group, at least one
/// @param having     which groups to return, or {@code null} for all
public record AggregateQuery(EntityMetadata from,
                             BooleanCondition where,
                             List<GroupField> groupBy,
                             List<Aggregate> aggregates,
                             HavingCondition having,
                             List<SortKey> orderBy,
                             PageInfo page) implements SpeedyBody {

    public AggregateQuery {
        groupBy = List.copyOf(groupBy);
        aggregates = List.copyOf(aggregates);
        orderBy = List.copyOf(orderBy);
    }

    @Override
    public SpeedyRequestType getType() {
        return SpeedyRequestType.AGGREGATE;
    }

    public AggregateQuery withWhere(BooleanCondition where) {
        return new AggregateQuery(from, where, groupBy, aggregates, having, orderBy, page);
    }
}

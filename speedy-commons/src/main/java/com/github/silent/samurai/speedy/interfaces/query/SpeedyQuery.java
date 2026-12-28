package com.github.silent.samurai.speedy.interfaces.query;

import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.interfaces.request.SpeedyBody;

import java.util.List;
import java.util.Set;

public interface SpeedyQuery extends SpeedyBody {

    String getResponseFormat();

    EntityMetadata getFrom();

    BooleanCondition getWhere();

    List<String> getGroupBy();

    Condition getHaving();

    List<OrderBy> getOrderByList();

    PageInfo getPageInfo();

    Set<String> getExpand();

    /// The fields to load; empty for all of them.
    Set<String> getSelect();

    /// The fields to return; empty for all of them. Differs from {@link #getSelect()} only if fields
    /// have to be loaded that the caller did not ask for.
    default Set<String> getResponseSelect() {
        return getSelect();
    }

    boolean isCountRequest();

}

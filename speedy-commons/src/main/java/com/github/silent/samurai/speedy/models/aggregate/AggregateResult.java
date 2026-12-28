package com.github.silent.samurai.speedy.models.aggregate;

import java.math.BigInteger;
import java.util.List;

/// @param rows       the groups on the requested page
/// @param totalCount the number of groups on all pages
public record AggregateResult(List<AggregateRow> rows, BigInteger totalCount) {
}

package com.github.silent.samurai.speedy.policy.condition;

/// What a condition says about a row.
///
/// {@link #UNDECIDED} means that the condition cannot be applied as it is written: it names a field the
/// entity does not have, or a variable the caller's context does not set. It is not the same as
/// {@link #NOT_MET}. Which way is safe depends on the rule: such a condition must not let an Allow grant
/// anything, and must not make a Deny disappear.
public enum ConditionResult {
    MET,
    NOT_MET,
    UNDECIDED;

    static ConditionResult of(boolean met) {
        return met ? MET : NOT_MET;
    }

    /// Both have to be met. If one is not, the other one does not matter.
    public ConditionResult and(ConditionResult other) {
        if (this == NOT_MET || other == NOT_MET) {
            return NOT_MET;
        }
        return this == UNDECIDED || other == UNDECIDED ? UNDECIDED : MET;
    }

    /// One of them has to be met. If one is, the other one does not matter.
    public ConditionResult or(ConditionResult other) {
        if (this == MET || other == MET) {
            return MET;
        }
        return this == UNDECIDED || other == UNDECIDED ? UNDECIDED : NOT_MET;
    }
}

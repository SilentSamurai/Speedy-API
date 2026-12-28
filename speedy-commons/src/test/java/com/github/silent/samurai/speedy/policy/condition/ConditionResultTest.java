package com.github.silent.samurai.speedy.policy.condition;

import org.junit.jupiter.api.Test;

import static com.github.silent.samurai.speedy.policy.condition.ConditionResult.MET;
import static com.github.silent.samurai.speedy.policy.condition.ConditionResult.NOT_MET;
import static com.github.silent.samurai.speedy.policy.condition.ConditionResult.UNDECIDED;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ConditionResultTest {

    @Test
    void undecidedMattersOnlyIfTheRestDoesNotSettleIt() {
        assertBoth(MET, MET, MET);
        assertBoth(NOT_MET, MET, NOT_MET);
        assertBoth(NOT_MET, NOT_MET, NOT_MET);
        assertBoth(UNDECIDED, UNDECIDED, MET);
        assertBoth(NOT_MET, UNDECIDED, NOT_MET);
        assertBoth(UNDECIDED, UNDECIDED, UNDECIDED);

        assertEither(MET, MET, MET);
        assertEither(MET, MET, NOT_MET);
        assertEither(NOT_MET, NOT_MET, NOT_MET);
        assertEither(MET, UNDECIDED, MET);
        assertEither(UNDECIDED, UNDECIDED, NOT_MET);
        assertEither(UNDECIDED, UNDECIDED, UNDECIDED);
    }

    private static void assertBoth(ConditionResult expected, ConditionResult one, ConditionResult other) {
        assertEquals(expected, one.and(other));
        assertEquals(expected, other.and(one));
    }

    private static void assertEither(ConditionResult expected, ConditionResult one, ConditionResult other) {
        assertEquals(expected, one.or(other));
        assertEquals(expected, other.or(one));
    }
}

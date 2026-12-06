package com.dzk678.itemlimiter.tracking;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LimitMathTest {

    // ---------------------------------------------------------------- threshold

    @Test
    void oneMorePermittedUpToTheLimit() {
        assertFalse(LimitMath.wouldExceed(1, 0, 1), "0/1: the first mace may be crafted");
        assertTrue(LimitMath.wouldExceed(1, 1, 1), "1/1: a second mace is refused");
        assertFalse(LimitMath.wouldExceed(16, 12, 4), "12 + 4 = 16 lands exactly on the limit");
        assertTrue(LimitMath.wouldExceed(16, 12, 5));
    }

    @Test
    void zeroLimitForbidsEverything() {
        assertTrue(LimitMath.wouldExceed(0, 0, 1));
        assertEquals(0, LimitMath.room(0, 0));
        assertEquals(0, LimitMath.keepUntracked(0, 0, 64));
    }

    @Test
    void negativeLimitIsUnlimited() {
        assertFalse(LimitMath.wouldExceed(LimitMath.UNLIMITED, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, LimitMath.room(LimitMath.UNLIMITED, 1_000_000));
        assertEquals(64, LimitMath.keepUntracked(LimitMath.UNLIMITED, 1_000_000, 64));
    }

    @Test
    void thresholdDoesNotOverflow() {
        assertTrue(LimitMath.wouldExceed(Integer.MAX_VALUE, Integer.MAX_VALUE, 1));
    }

    @Test
    void roomIsNeverNegativeAfterLimitWasLowered() {
        // An admin lowered the limit from 5 to 2 while 5 exist.
        assertEquals(0, LimitMath.room(2, 5));
        assertTrue(LimitMath.wouldExceed(2, 5, 1));
    }

    @Test
    void untrackedStackIsTrimmedToTheRemainingRoom() {
        assertEquals(3, LimitMath.keepUntracked(10, 7, 16));
        assertEquals(16, LimitMath.keepUntracked(64, 0, 16));
        assertEquals(0, LimitMath.keepUntracked(10, 10, 1));
    }

    // ---------------------------------------------------------------- splitting vs duplication

    @Test
    void legitimateSplitIsNotADuplicate() {
        // One UUID registered for 16 items, split 10 + 6: running totals 10, then 16.
        assertEquals(0, LimitMath.duplicateExcess(16, 10, 10));
        assertEquals(0, LimitMath.duplicateExcess(16, 16, 6));
    }

    @Test
    void partlyConsumedStackIsNotADuplicate() {
        assertEquals(0, LimitMath.duplicateExcess(16, 9, 9));
    }

    @Test
    void clonedUnstackableItemIsCaught() {
        // A mace (count 1) seen twice in one sweep: the second copy is excess.
        assertEquals(0, LimitMath.duplicateExcess(1, 1, 1));
        assertEquals(1, LimitMath.duplicateExcess(1, 2, 1));
    }

    @Test
    void excessFromASplitDuplicateOnlyRemovesTheOverflow() {
        // 16 registered; halves 10 + 10 seen -> 4 too many, taken from the second stack only.
        assertEquals(0, LimitMath.duplicateExcess(16, 10, 10));
        assertEquals(4, LimitMath.duplicateExcess(16, 20, 10));
    }

    @Test
    void excessNeverExceedsTheStackBeingInspected() {
        // A third full copy when the total is already far over: only this stack's 16 can be removed.
        assertEquals(16, LimitMath.duplicateExcess(16, 48, 16));
    }
}

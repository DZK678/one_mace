package com.dzk678.itemlimiter.tracking;

/**
 * Pure limit arithmetic shared by crafting guards, sightings and creative-clone handling. No Minecraft types, so it is
 * unit-tested headlessly. A negative limit means "not limited"; {@code 0} means "none may exist".
 */
public final class LimitMath {
    public static final int UNLIMITED = -1;

    private LimitMath() {}

    /**
     * Strict threshold: creating {@code count} more is refused only if it would push the world total <em>past</em>
     * the limit ({@code active + count > limit}). At {@code 0 / 1} one more is allowed.
     */
    public static boolean wouldExceed(int limit, int active, int count) {
        return limit >= 0 && (long) active + count > limit;
    }

    /** How many more items may come into existence: {@link Integer#MAX_VALUE} if unlimited, never negative. */
    public static int room(int limit, int active) {
        return limit < 0 ? Integer.MAX_VALUE : Math.max(0, limit - active);
    }

    /**
     * Items to remove from a stack carrying a registered UUID. {@code seenTotal} is the number of items with that UUID
     * seen so far in this sweep, this stack included. Legitimate splits (halves summing to at most {@code tracked})
     * yield 0; only copies beyond the recorded count are excess, and never more than this stack holds.
     */
    public static int duplicateExcess(int tracked, int seenTotal, int stackCount) {
        return seenTotal > tracked ? Math.min(seenTotal - tracked, stackCount) : 0;
    }

    /** How many items of an untracked stack may be kept (and registered); the rest is voided. */
    public static int keepUntracked(int limit, int active, int stackCount) {
        return Math.min(stackCount, room(limit, active));
    }
}

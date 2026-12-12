package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** What keeps a crater from stalling the server: a limit on the time it takes each tick. */
final class NukeWork {
    /** Limit both elapsed carving time and the block updates Paper will process at the end of the tick. */
    static final int SLICES_PER_TICK = 3;
    /** Two simultaneous craters leave most of the server tick for the rest of the world. */
    static final long CARVE_NANOS_PER_TICK = 6_000_000L;

    private NukeWork() {
    }

    /**
     * Runs {@code step} while there is work, at most {@code maxSteps} times, and starts no further step once
     * {@code budgetNanos} are spent. The first step always runs, so the work ends however slow the server is.
     */
    static int runWithin(int maxSteps, long budgetNanos, LongSupplier clock, BooleanSupplier pending, Runnable step) {
        long start = clock.getAsLong();
        int done = 0;
        while (done < maxSteps && pending.getAsBoolean() && (done == 0 || clock.getAsLong() - start < budgetNanos)) {
            step.run();
            done++;
        }
        return done;
    }
}

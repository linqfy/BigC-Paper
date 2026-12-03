package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NukeWorkTest {
    @Test
    void noMoreStepsStartOnceTheTimeIsSpent() {
        AtomicLong clock = new AtomicLong();
        int done = NukeWork.runWithin(10, 12, clock::get, () -> true, () -> clock.addAndGet(5));
        assertEquals(3, done);
    }

    @Test
    void aSlowStepStillRunsSoTheCraterEnds() {
        AtomicLong clock = new AtomicLong();
        assertEquals(1, NukeWork.runWithin(10, 12, clock::get, () -> true, () -> clock.addAndGet(500)));
    }

    @Test
    void fastStepsKeepTheStepLimit() {
        assertEquals(10, NukeWork.runWithin(10, 12, () -> 0L, () -> true, () -> { }));
    }

    @Test
    void nothingRunsWithoutPendingWork() {
        AtomicInteger left = new AtomicInteger(2);
        assertEquals(2, NukeWork.runWithin(10, 12, () -> 0L, () -> left.get() > 0, left::decrementAndGet));
        assertEquals(0, NukeWork.runWithin(10, 12, () -> 0L, () -> false, () -> { }));
    }
}

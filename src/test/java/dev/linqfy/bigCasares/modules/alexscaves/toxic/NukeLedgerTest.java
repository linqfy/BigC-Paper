package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The world's record of lit bombs that have not blown up yet. */
class NukeLedgerTest {
    @Test
    void positionsSurvivePackingAnywhereInTheWorld() {
        int[][] spots = {{0, 0, 0}, {1231123, 91, -123123}, {-29_999_999, -64, 29_999_999}, {5, 319, -5}, {-1, -1, -1}};
        for (int[] spot : spots) {
            long packed = NukeLedger.pack(spot[0], spot[1], spot[2]);
            assertEquals(spot[0], NukeLedger.x(packed));
            assertEquals(spot[1], NukeLedger.y(packed));
            assertEquals(spot[2], NukeLedger.z(packed));
        }
    }

    @Test
    void aBombIsRecordedOnceAndForgottenAlone() {
        long a = NukeLedger.pack(1, 2, 3);
        long b = NukeLedger.pack(4, 5, 6);
        long[] both = NukeLedger.with(NukeLedger.with(new long[0], a), b);
        assertArrayEquals(both, NukeLedger.with(both, a));
        assertArrayEquals(new long[] {b}, NukeLedger.without(both, a));
        assertArrayEquals(new long[0], NukeLedger.without(new long[] {b}, b));
    }
}

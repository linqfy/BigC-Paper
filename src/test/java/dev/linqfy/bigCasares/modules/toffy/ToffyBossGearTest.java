package dev.linqfy.bigCasares.modules.toffy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToffyBossGearTest {

    @Test
    void gearIsTheShareOfTheMaximumLevel() {
        assertEquals(0.0, ToffyBossGear.fraction(0, 200));
        assertEquals(0.5, ToffyBossGear.fraction(100, 200));
        assertEquals(1.0, ToffyBossGear.fraction(200, 200));
    }

    @Test
    void brokenOrOutOfRangeLevelsStayBetweenZeroAndOne() {
        assertEquals(1.0, ToffyBossGear.fraction(500, 200));
        assertEquals(0.0, ToffyBossGear.fraction(-5, 200));
        assertEquals(0.0, ToffyBossGear.fraction(Double.NaN, 200));
        assertEquals(0.0, ToffyBossGear.fraction(100, 0), "sin maximo no suma nada");
    }

    @Test
    void theFullKitMakesTheBossFiftyPercentStronger() {
        assertEquals(1.0, ToffyBossGear.factor(0));
        assertEquals(1.25, ToffyBossGear.factor(0.5));
        assertEquals(1.5, ToffyBossGear.factor(1));
        assertEquals(1.5, ToffyBossGear.factor(7), "nunca mas que el kit completo");
    }

    @Test
    void theSummonNoteOnlyAppearsWithGear() {
        assertEquals("", ToffyBossGear.note(0));
        assertTrue(ToffyBossGear.note(1).contains("+50%"));
    }
}

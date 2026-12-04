package dev.linqfy.bigCasares.modules.caichet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EyeDifficultyTest {

    @Test
    void withoutGearItIsTheOriginalEye() {
        EyeDifficulty eye = EyeDifficulty.of(0, 200);

        assertEquals(3, eye.hits());
        assertEquals(70, eye.hoverTicks());
        assertEquals(24, eye.chargeTicks());
        assertEquals(70, eye.swoopTicks());
        assertEquals(4.0, eye.beamDamage(20, 0), 1e-9);
        assertEquals(EyeDifficulty.Armor.NONE, eye.armor());
    }

    @Test
    void atLevel200ItTakesTwentyHitsAndOneBeamKills() {
        EyeDifficulty eye = EyeDifficulty.of(200, 200);

        assertEquals(20, eye.hits());
        assertTrue(eye.lethal());
        // Proteccion y Resistencia IV dejan pasar el 4 % cada una; igual tiene que matar
        assertTrue(eye.beamDamage(40, 20) * 0.2 * 0.2 >= 60);
        assertEquals(EyeDifficulty.Armor.NETHERITE, eye.armor());
    }

    @Test
    void itGrowsExponentiallyAndStaysInRange() {
        assertEquals(8, EyeDifficulty.of(100, 200).hits());
        assertFalse(EyeDifficulty.of(199, 200).lethal());
        int previousStep = 0;
        for (int level = 50; level <= 200; level += 50) {
            int step = EyeDifficulty.of(level, 200).hits() - EyeDifficulty.of(level - 50, 200).hits();
            assertTrue(step >= previousStep, "cada tramo suma al menos lo del anterior");
            previousStep = step;
        }
        assertEquals(20, EyeDifficulty.of(500, 200).hits());
        assertEquals(3, EyeDifficulty.of(-10, 200).hits());
        assertEquals(3, EyeDifficulty.of(Double.NaN, 200).hits());
        assertEquals(3, EyeDifficulty.of(100, 0).hits());
    }
}

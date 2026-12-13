package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AcidRainContaminationMeterTest {

    @Test
    void risesFasterAtWorseLevelsAndStopsAtFull() {
        AcidRainContaminationMeter meter = new AcidRainContaminationMeter();
        meter.exposed("a", AcidRainLevel.ACID, 5);
        meter.exposed("b", AcidRainLevel.CHEMICAL, 5);
        assertEquals(10, meter.value("a"), 1e-9);
        assertEquals(20, meter.value("b"), 1e-9);
        meter.exposed("b", AcidRainLevel.CHEMICAL, 60);
        assertEquals(100, meter.value("b"), 1e-9);
    }

    @Test
    void fallsUnderARoofAndWashesOff() {
        AcidRainContaminationMeter meter = new AcidRainContaminationMeter();
        meter.exposed("a", AcidRainLevel.TOXIC, 20); // 60
        meter.sheltered("a", 4);                      // 40
        assertEquals(40, meter.value("a"), 1e-9);
        meter.sheltered("a", 100);
        assertEquals(0, meter.value("a"), 1e-9);
        meter.exposed("a", AcidRainLevel.TOXIC, 10);
        meter.clear("a");
        assertEquals(0, meter.value("a"), 1e-9);
    }

    @Test
    void anyAcidLightsAPieceAndAFullMeterHurtsHalfAgainAsMuch() {
        AcidRainContaminationMeter meter = new AcidRainContaminationMeter();
        assertEquals(0, meter.pieces("a", 10));
        assertEquals(1.0, meter.damageMultiplier("a"), 1e-9);
        meter.exposed("a", AcidRainLevel.ACID, 0.5); // 1 point
        assertEquals(1, meter.pieces("a", 10));
        meter.exposed("a", AcidRainLevel.ACID, 60);  // full
        assertEquals(10, meter.pieces("a", 10));
        assertEquals(1.5, meter.damageMultiplier("a"), 1e-9);
    }

    @Test
    void theActionBarSaysTheDamageInHearts() {
        assertEquals("−0,25❤", AcidRainHud.hearts(0.25));
        assertEquals("−0,5❤", AcidRainHud.hearts(0.5));
        assertEquals("−0,13❤", AcidRainHud.hearts(0.125));
        assertEquals("−0,75❤", AcidRainHud.hearts(0.8));
        assertEquals("−1❤", AcidRainHud.hearts(1.0));
        assertEquals("−1,5❤", AcidRainHud.hearts(1.5));
        // Good gear brings it under a quarter heart: still shown, in hundredths, never as "−0".
        assertEquals("−0,05❤", AcidRainHud.hearts(0.05));
        assertEquals("−0,06❤", AcidRainHud.hearts(0.0625));
        assertEquals("−0,01❤", AcidRainHud.hearts(0.001));
        assertEquals("−0❤", AcidRainHud.hearts(0));
    }
}

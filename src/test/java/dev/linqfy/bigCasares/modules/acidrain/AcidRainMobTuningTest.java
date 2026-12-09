package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainMobTuningTest {

    @Test
    void productionConfigGivesEachFamilyItsOwnRole() {
        AcidRainMobSettings mobs = production().mobs();
        AcidRainMobStats crawler = mobs.tuning().statsFor(AcidRainMobType.CRAWLER);
        AcidRainMobStats brute = mobs.tuning().statsFor(AcidRainMobType.BRUTE);
        AcidRainMobStats spitter = mobs.tuning().statsFor(AcidRainMobType.SPITTER);

        assertTrue(crawler.speed() > brute.speed() && crawler.speed() > spitter.speed(), "crawler is the fast one");
        assertTrue(brute.health() > crawler.health() && brute.health() > spitter.health(), "brute is the tank");
        assertTrue(brute.knockbackResistance() > 0.0);
        // Casual balance: on Hard (x1.5) a brute hit stays under 4 hearts.
        assertTrue(brute.damage() * 1.5 < 8.0, "brute hits too hard for casual play: " + brute.damage());
        assertTrue(mobs.tuning().minDistance() >= 8, "mobs must not appear next to the player");
        assertTrue(mobs.tuning().lunge().enabled() && mobs.tuning().slam().enabled() && mobs.tuning().spit().enabled());
    }

    @Test
    void lootIsPerFamilyAndTheMasterSwitchTurnsItAllOff() {
        AcidRainMobSettings mobs = production().mobs();
        assertEquals(100, mobs.dropsFor(AcidRainMobType.BRUTE).chancePercent());
        assertTrue(mobs.dropsFor(AcidRainMobType.CRAWLER).chancePercent() < 100);

        YamlConfiguration yaml = productionYaml();
        yaml.set("acid-rain.mobs.drops.enabled", false);
        AcidRainMobSettings off = AcidRainSettingsLoader.load(yaml).settings().mobs();
        for (AcidRainMobType type : AcidRainMobType.values()) {
            assertFalse(off.dropsFor(type).enabled());
        }
    }

    @Test
    void anOlderConfigKeepsItsGlobalLootForEveryFamily() {
        YamlConfiguration yaml = productionYaml();
        yaml.set("acid-rain.mobs.tuning", null);
        yaml.set("acid-rain.mobs.drops.chance-percent", 100);
        yaml.set("acid-rain.mobs.drops.min-amount", 1);
        yaml.set("acid-rain.mobs.drops.max-amount", 2);
        AcidRainMobSettings mobs = AcidRainSettingsLoader.load(yaml).settings().mobs();

        for (AcidRainMobType type : AcidRainMobType.values()) {
            AcidRainMobDropSettings drops = mobs.dropsFor(type);
            assertEquals(100, drops.chancePercent(), type.name());
            assertEquals(1, drops.minAmount());
            assertEquals(2, drops.maxAmount());
        }
    }

    @Test
    void absurdValuesAreClampedInsteadOfBreakingTheMobs() {
        YamlConfiguration yaml = productionYaml();
        yaml.set("acid-rain.mobs.tuning.brute.health", -5);
        yaml.set("acid-rain.mobs.tuning.brute.speed", 9.0);
        yaml.set("acid-rain.mobs.tuning.brute.slam.windup-ticks", 0);
        yaml.set("acid-rain.mobs.tuning.crawler.lunge.max-range", 1.0);
        AcidRainMobTuning tuning = AcidRainSettingsLoader.load(yaml).settings().mobs().tuning();

        assertEquals(1.0, tuning.statsFor(AcidRainMobType.BRUTE).health());
        assertEquals(0.6, tuning.statsFor(AcidRainMobType.BRUTE).speed());
        assertTrue(tuning.slam().windupTicks() >= 4, "the slam always keeps a visible warning");
        assertTrue(tuning.lunge().maxRange() >= tuning.lunge().minRange());
    }

    private static AcidRainSettings production() {
        return AcidRainSettingsLoader.load(productionYaml()).settings();
    }

    private static YamlConfiguration productionYaml() {
        return YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
    }
}

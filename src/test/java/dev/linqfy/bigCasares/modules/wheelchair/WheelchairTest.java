package dev.linqfy.bigCasares.modules.wheelchair;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WheelchairTest {

    private static final double FASTEST_VANILLA_HORSE = 14.23;
    private static final Path ASSETS = Path.of("src/main/resources/bettermodel");

    private final UUID chair = UUID.randomUUID();

    @Test
    void moduleIsCreatedByThePluginAndEnabledByDefault() throws Exception {
        WheelchairModule module = new WheelchairModule(null);
        assertEquals("wheelchair", module.getId());
        assertDoesNotThrow(() -> module.onEnable(new RuntimeRegistrationScope()));
        assertDoesNotThrow(module::onDisable);
        CompiledClass main = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.BigCasares");
        assertTrue(main.calls("dev/linqfy/bigCasares/modules/wheelchair/WheelchairModule", "<init>"));
        assertTrue(shippedConfig().getBoolean("modules.wheelchair.enabled"));
    }

    @Test
    void shippedChairIsFasterThanAnyVanillaHorse() {
        WheelchairSettings shipped = WheelchairSettings.load(shippedConfig());
        assertEquals(WheelchairSettings.load(null), shipped, "the shipped config and the fallback agree");
        assertTrue(shipped.speed() > FASTEST_VANILLA_HORSE);
    }

    @Test
    void settingsStayInsideUsableRanges() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("wheelchair.speed", 500.0);
        config.set("wheelchair.jump-strength", -3.0);
        assertEquals(new WheelchairSettings(40.0, 0.1), WheelchairSettings.load(config));
    }

    @Test
    void reachesTopSpeedWhereTheRiderLooksAndThenStops() {
        Vector velocity = drive(new Vector(0.0, -0.1, 0.0), -90.0F, 1, 60);
        assertEquals(18.0 / 20.0, velocity.getX(), 0.01, "yaw -90 looks to +X");
        assertEquals(0.0, velocity.getZ(), 0.01);
        assertEquals(-0.1, velocity.getY(), 1.0E-9, "gravity is left alone");
        assertEquals(0.0, drive(velocity, -90.0F, 0, 60).getX(), 0.01);
    }

    @Test
    void leftIsToTheLeftAndReverseIsSlower() {
        assertTrue(WheelchairDrive.steer(new Vector(), 0.0F, 0, 1, 18.0, true).getX() > 0.0, "yaw 0: left is +X");
        double reverse = drive(new Vector(), 0.0F, -1, 60).getZ();
        assertTrue(reverse < 0.0 && reverse > -0.5);
    }

    private static Vector drive(Vector velocity, float yaw, int forward, int ticks) {
        Vector current = velocity;
        for (int tick = 0; tick < ticks; tick++) {
            current = WheelchairDrive.steer(current, yaw, forward, 0, 18.0, true);
        }
        return current;
    }

    @Test
    void breaksAfterFiveQuickPunchesLikeABoat() {
        WheelchairHits hits = new WheelchairHits();
        for (int punch = 0; punch < 4; punch++) {
            assertFalse(hits.hit(chair, 1.0, 100));
        }
        assertTrue(hits.hit(chair, 1.0, 100));
        assertFalse(hits.hit(chair, 1.0, 100), "a broken chair leaves no hits behind");
    }

    @Test
    void aStrongHitBreaksItAtOnceAndSlowHitsNeverDo() {
        assertTrue(new WheelchairHits().hit(chair, 7.0, 0));
        WheelchairHits hits = new WheelchairHits();
        for (int punch = 0; punch < 50; punch++) {
            assertFalse(hits.hit(chair, 1.0, punch * 20L), "each punch wears off before the next one");
        }
    }

    @Test
    void hitsAreCountedPerChair() {
        WheelchairHits hits = new WheelchairHits();
        assertFalse(hits.hit(chair, 3.0, 0));
        assertFalse(hits.hit(UUID.randomUUID(), 3.0, 0));
        hits.forget(chair);
        assertFalse(hits.hit(chair, 3.0, 0));
    }

    @Test
    void fallsAndWaterDoNotHurtIt() {
        assertTrue(WheelchairHits.counts(DamageCause.ENTITY_ATTACK));
        assertTrue(WheelchairHits.counts(DamageCause.ENTITY_EXPLOSION));
        assertFalse(WheelchairHits.counts(DamageCause.FALL));
        assertFalse(WheelchairHits.counts(DamageCause.DROWNING));
        assertFalse(WheelchairHits.counts(DamageCause.SUFFOCATION));
    }

    @Test
    void theFlipLastsAsLongAsTheJump() {
        int full = WheelchairJump.airTicks(WheelchairSettings.DEFAULT_JUMP_STRENGTH);
        int half = WheelchairJump.airTicks(WheelchairSettings.DEFAULT_JUMP_STRENGTH * 0.5);
        assertTrue(half < full);
        assertEquals(full, WheelchairJump.ANIMATION_TICKS
            / WheelchairJump.animationSpeed(WheelchairSettings.DEFAULT_JUMP_STRENGTH), 1.0E-3);
        assertEquals(WheelchairJump.MIN_FLIP_TICKS, WheelchairJump.ANIMATION_TICKS
            / WheelchairJump.animationSpeed(0.1), 1.0E-3, "a tiny hop is not a blur");
    }

    @Test
    void playersWithoutASkinFlipWithTheOneTheClientGivesThem() {
        // the client picks floorMod(uuid.hashCode(), 18): nine slim skins first, then the same nine wide
        assertEquals(6, WheelchairSkins.defaultIndex(new UUID(0L, 6L)));
        assertEquals(17, WheelchairSkins.defaultIndex(new UUID(0L, -1L >>> 32)), "negative hashes wrap around");
        assertTrue(WheelchairSkins.isSlim(8));
        assertFalse(WheelchairSkins.isSlim(9));
    }

    @Test
    void chairAndRiderFlipOnceAroundTheSameAxisInStep() throws Exception {
        Map<Double, Double> chairTurn = backflip(ASSETS.resolve("models/bigcasares_wheelchair.bbmodel"), "root");
        Map<Double, Double> riderTurn = backflip(
            ASSETS.resolve("players/bigcasares_wheelchair_rider.bbmodel"), "rider_root");
        assertEquals(chairTurn, riderTurn);
        assertEquals(0.0, chairTurn.get(0.0));
        assertEquals(360.0, Math.abs(chairTurn.get(1.0)), "one whole turn, so it lands upright");
    }

    /** Giro sobre X de ese hueso en cada instante de la animación "backflip". */
    private static Map<Double, Double> backflip(Path file, String bone) throws Exception {
        JsonObject model = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<Double, Double> turn = new HashMap<>();
        for (var element : model.getAsJsonArray("animations")) {
            JsonObject animation = element.getAsJsonObject();
            if (!animation.get("name").getAsString().equals("backflip")) {
                continue;
            }
            assertEquals(WheelchairJump.ANIMATION_TICKS, animation.get("length").getAsDouble() * 20.0, 1.0E-6);
            for (var animator : animation.getAsJsonObject("animators").asMap().values()) {
                if (!animator.getAsJsonObject().get("name").getAsString().equals(bone)) {
                    continue;
                }
                for (var item : animator.getAsJsonObject().getAsJsonArray("keyframes")) {
                    JsonObject frame = item.getAsJsonObject();
                    if (frame.get("channel").getAsString().equals("rotation")) {
                        turn.put(frame.get("time").getAsDouble(), frame.getAsJsonArray("data_points")
                            .get(0).getAsJsonObject().get("x").getAsDouble());
                    }
                }
            }
        }
        return turn;
    }

    private static YamlConfiguration shippedConfig() {
        return YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
    }
}

package dev.linqfy.bigCasares.modules.brainrot67;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Brainrot67Test {

    private final FragmentPolicy policy = new FragmentPolicy(FragmentSettings.defaults());

    @Test
    void exposesStableModuleIdAndDoesNothingWithoutAPlugin() {
        Brainrot67Module module = new Brainrot67Module(null);
        assertEquals("brainrot67", module.getId());
        assertDoesNotThrow(() -> module.onEnable(new RuntimeRegistrationScope()));
        assertDoesNotThrow(module::onDisable);
    }

    @Test
    void spawnsRarelyBelowTheCapAndNeverNextToAnother() {
        assertTrue(policy.shouldSpawn(0, 0, 0.01));
        assertFalse(policy.shouldSpawn(0, 0, 0.5), "most rolls miss: they are rare");
        assertFalse(policy.shouldSpawn(0, 1, 0.0), "one already near the player");
        assertFalse(policy.shouldSpawn(4, 0, 0.0), "server cap reached");
        assertTrue(policy.shouldSpawn(3, 0, 0.0));
    }

    @Test
    void everyEntityCanBePicked() {
        Set<FragmentMob> picked = EnumSet.noneOf(FragmentMob.class);
        for (int i = 0; i < 1000; i++) {
            picked.add(FragmentPolicy.pick(i / 1000.0));
        }
        picked.add(FragmentPolicy.pick(1.0));
        assertEquals(EnumSet.allOf(FragmentMob.class), picked);
        assertEquals(FragmentMob.LABURINI, FragmentPolicy.pick(-1.0));
    }

    @Test
    void theirOwnFragmentIsTheOnlyThingTheyCanDrop() {
        assertFalse(FragmentPolicy.blocksDrop(true, true), "the death drop goes through the drop event too");
        assertTrue(FragmentPolicy.blocksDrop(true, false), "no eggs");
        assertFalse(FragmentPolicy.blocksDrop(false, false), "other mobs are left alone");
    }

    @Test
    void chestplateOnlySoftensVanillaMobsAndHunger() {
        assertEquals(8.5, policy.damage(10.0, true, true), 1.0E-9);
        assertEquals(10.0, policy.damage(10.0, true, false), 1.0E-9, "players and BigCasares mobs hit as usual");
        assertEquals(10.0, policy.damage(10.0, false, true), 1.0E-9, "only while wearing it");
        assertEquals(0.6f, policy.exhaustion(1.0f, true), 1.0E-6);
        assertEquals(1.0f, policy.exhaustion(1.0f, false), 1.0E-6);
    }

    @Test
    void scaledVanillaMobsAreStillVanilla() {
        assertTrue(FragmentPolicy.isVanillaMob(true, false, Set.of()));
        assertTrue(FragmentPolicy.isVanillaMob(true, false, Set.of("mob_scaled")), "mob-scaling marks every monster");
        assertTrue(FragmentPolicy.isVanillaMob(true, false, Set.of("mob_scaled", "cursed_mutation")));
        assertTrue(FragmentPolicy.isVanillaMob(true, false, Set.of("blood_moon_health", "blood_moon_speed")));
        assertFalse(FragmentPolicy.isVanillaMob(true, false, Set.of("custom_entity", "fragment_mob")), "one of ours");
        assertFalse(FragmentPolicy.isVanillaMob(true, false, Set.of("mob_scaled", "pve_boss_id")), "a boss");
        assertFalse(FragmentPolicy.isVanillaMob(false, true, Set.of()), "a player");
        assertFalse(FragmentPolicy.isVanillaMob(false, false, Set.of()), "an armor stand or a block");
    }

    @Test
    void shippedConfigLoadsWithDefaultsAndBadValuesAreClamped() {
        YamlConfiguration shipped = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(shipped.getBoolean("modules.brainrot67.enabled"));
        assertEquals(FragmentSettings.defaults(), FragmentSettings.load(shipped));

        YamlConfiguration bad = new YamlConfiguration();
        bad.set("brainrot67.spawn-chance", 3.0);
        bad.set("brainrot67.spawn-interval-ticks", 1);
        bad.set("brainrot67.min-distance", 60.0);
        bad.set("brainrot67.max-distance", 10.0);
        bad.set("brainrot67.despawn-radius", 5.0);
        bad.set("brainrot67.pechera.mob-damage-multiplier", -1.0);
        FragmentSettings settings = FragmentSettings.load(bad);
        assertEquals(1.0, settings.spawnChance());
        assertEquals(20L, settings.spawnIntervalTicks());
        assertEquals(60.0, settings.maxDistance(), "max is never below min");
        assertEquals(60.0, settings.despawnRadius(), "they never despawn where they spawn");
        assertEquals(0.0, settings.mobDamageMultiplier());
    }

    @Test
    void idsAndNamesAreUniqueAndEveryEntityHasItsModel() throws Exception {
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (FragmentMob mob : FragmentMob.values()) {
            assertTrue(ids.add(mob.id()), mob.id());
            assertTrue(names.add(mob.displayName()), mob.displayName());
            assertEquals(mob, FragmentMob.fromId(mob.id().toUpperCase()).orElseThrow());
            Path model = Path.of("src/main/resources/bettermodel/models", mob.modelKey() + ".bbmodel");
            assertTrue(Files.isRegularFile(model), model.toString());
            JsonObject json = JsonParser.parseString(Files.readString(model, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(mob.modelKey(), json.get("name").getAsString());
            assertFalse(json.getAsJsonArray("elements").isEmpty());
        }
        assertTrue(FragmentMob.fromId("shrek").isEmpty());
        assertTrue(FragmentMob.fromId(null).isEmpty());

        CompiledClass installer = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.modules.model.BetterModelAssetInstaller");
        for (FragmentMob mob : FragmentMob.values()) {
            assertTrue(installer.hasConstant(mob.modelKey()), "the installer has to copy " + mob.modelKey());
        }
    }

    @Test
    void chestplateProtectsLikeNetherite() {
        assertEquals(8.0, FragmentItems.NETHERITE_ARMOR);
        assertEquals(3.0, FragmentItems.NETHERITE_TOUGHNESS);
        assertEquals(0.1, FragmentItems.NETHERITE_KNOCKBACK_RESISTANCE);
        assertEquals(592, FragmentItems.NETHERITE_DURABILITY);
    }

    @Test
    void laburiniExplodesAndItsScreenAndSoundShip() throws Exception {
        assertEquals(org.bukkit.entity.EntityType.CREEPER, FragmentMob.LABURINI.body());
        Path assets = Path.of("resourcepack/java/assets/bigcasares");
        for (int frame = 0; frame <= FragmentJumpscare.GROWTH_FRAMES; frame++) {
            Path texture = assets.resolve("textures/" + FragmentJumpscare.texture(frame) + ".png");
            assertTrue(Files.isRegularFile(texture), texture.toString());
        }
        Path soundAssets = Path.of("resourcepack/java/assets/brainrot67");
        assertTrue(Files.isRegularFile(soundAssets.resolve("sounds/detonacion.ogg")));
        JsonObject sounds = JsonParser.parseString(Files.readString(soundAssets.resolve("sounds.json"),
            StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(sounds.has(FragmentJumpscare.SOUND.substring("brainrot67:".length())));
    }

    @Test
    void theScreenGrowsAndThenStaysFull() {
        assertEquals(0, FragmentJumpscare.frame(0));
        assertEquals(1, FragmentJumpscare.frame(FragmentJumpscare.TICKS_PER_FRAME));
        assertEquals(FragmentJumpscare.GROWTH_FRAMES, FragmentJumpscare.frame(FragmentJumpscare.DURATION_TICKS - 1));
        assertEquals("misc/solicitud_trabajo_1", FragmentJumpscare.texture(0));
        assertEquals("misc/solicitud_trabajo", FragmentJumpscare.texture(FragmentJumpscare.GROWTH_FRAMES));
    }

    @Test
    void itemAndArmorTexturesAreInThePack() {
        Path assets = Path.of("resourcepack/java/assets/bigcasares");
        for (String item : List.of(FragmentItems.FRAGMENT, FragmentItems.CHESTPLATE)) {
            assertTrue(Files.isRegularFile(assets.resolve("items/" + item + ".json")), item);
            assertTrue(Files.isRegularFile(assets.resolve("models/item/" + item + ".json")), item);
            assertTrue(Files.isRegularFile(assets.resolve("textures/item/" + item + ".png")), item);
        }
        assertTrue(Files.isRegularFile(assets.resolve("equipment/" + FragmentItems.CHESTPLATE + ".json")));
        assertTrue(Files.isRegularFile(
            assets.resolve("textures/entity/equipment/humanoid/" + FragmentItems.CHESTPLATE + ".png")));
    }

    @Test
    void moduleIsRegisteredWithItsCommandAndPermission() throws Exception {
        CompiledClass main = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.BigCasares");
        assertTrue(main.calls("dev/linqfy/bigCasares/modules/brainrot67/Brainrot67Module", "<init>"));

        YamlConfiguration plugin = new YamlConfiguration();
        plugin.options().pathSeparator('/');
        plugin.load(new File("src/main/resources/plugin.yml"));
        assertEquals("bigcasares.brainrot67.admin", plugin.getString("commands/brainrot67/permission"));
        assertEquals("op", plugin.getString("permissions/bigcasares.brainrot67.admin/default"));
        assertTrue(plugin.getBoolean("permissions/bigcasares.*/children/bigcasares.brainrot67.admin"));
    }
}

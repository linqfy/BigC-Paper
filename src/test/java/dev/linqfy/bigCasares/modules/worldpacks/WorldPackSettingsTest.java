package dev.linqfy.bigCasares.modules.worldpacks;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPackSettingsTest {

    @Test
    void defaultsInstallEveryPinnedPack() {
        WorldPackSettings settings = WorldPackSettings.load(new YamlConfiguration());

        assertTrue(settings.download());
        assertTrue(settings.lootPatch());
        assertTrue(settings.densityPatch());
        assertTrue(settings.autoResetWorld());
        long defaultEnabled = WorldPackCatalog.packs().stream().filter(WorldPack::defaultEnabled).count();
        assertEquals(defaultEnabled, settings.enabledPacks().size());
        assertFalse(settings.enabled(WorldPackCatalog.CLIFFTREE));
    }

    @Test
    void readsPackTogglesAndWarnsAboutUnknownIds() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
            world-packs:
              download: false
              loot-patch: false
              density-patch: false
              first-run:
                auto-reset-world: false
              packs:
                terralith: false
                incendium: true
                not-a-pack: true
            """);

        WorldPackSettings settings = WorldPackSettings.load(yaml);
        assertFalse(settings.download());
        assertFalse(settings.lootPatch());
        assertFalse(settings.densityPatch());
        assertFalse(settings.autoResetWorld());
        assertFalse(settings.enabled(WorldPackCatalog.TERRALITH));
        assertTrue(settings.enabled(WorldPackCatalog.INCENDIUM));
        assertTrue(settings.warnings().stream().anyMatch(warning -> warning.contains("not-a-pack")));
    }

    @Test
    void clifftreeReplacesTheOverworldAndDisablesTerralithAndTerratonic() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
            world-packs:
              packs:
                clifftree: true
                terralith: true
                terratonic: true
            """);

        WorldPackSettings settings = WorldPackSettings.load(yaml);
        assertTrue(settings.enabled(WorldPackCatalog.CLIFFTREE));
        assertFalse(settings.enabled(WorldPackCatalog.TERRALITH));
        assertFalse(settings.enabled(WorldPackCatalog.TERRATONIC));
        assertTrue(settings.warnings().stream().anyMatch(warning -> warning.contains("clifftree")));
    }

    @Test
    void terratonicCannotBeEnabledWithoutTerralith() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
            world-packs:
              packs:
                terralith: false
                terratonic: true
            """);

        WorldPackSettings settings = WorldPackSettings.load(yaml);
        assertFalse(settings.enabled(WorldPackCatalog.TERRATONIC));
        assertTrue(settings.warnings().stream().anyMatch(warning -> warning.contains("terratonic")));
    }

    @Test
    void patchSignatureIsStableForTheSameSelection() {
        WorldPackSettings first = WorldPackSettings.load(new YamlConfiguration());
        WorldPackSettings second = WorldPackSettings.load(new YamlConfiguration());
        assertEquals(first.patchSignature(), second.patchSignature());
    }
}

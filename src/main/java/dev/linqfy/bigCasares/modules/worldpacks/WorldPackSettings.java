package dev.linqfy.bigCasares.modules.worldpacks;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@code world-packs} settings.
 *
 * @param download      fetch missing archives from their pinned official URL
 * @param lootPatch     apply the progression loot sanitizer after installation
 * @param densityPatch  lower the density of the most generous structure sets
 * @param autoResetWorld move the first vanilla world aside and restart once so the new
 *                       season generates with the packs
 * @param enabledPacks  catalog ids that should be installed
 * @param warnings      human-readable config problems, already shaped for the logger
 */
public record WorldPackSettings(
    boolean download,
    boolean lootPatch,
    boolean densityPatch,
    boolean autoResetWorld,
    Set<String> enabledPacks,
    List<String> warnings
) {

    public WorldPackSettings(
        boolean download,
        boolean lootPatch,
        boolean densityPatch,
        Set<String> enabledPacks,
        List<String> warnings
    ) {
        this(download, lootPatch, densityPatch, true, enabledPacks, warnings);
    }

    public WorldPackSettings {
        enabledPacks = java.util.Collections.unmodifiableSet(new LinkedHashSet<>(enabledPacks));
        warnings = List.copyOf(warnings);
    }

    public static WorldPackSettings defaults() {
        return new WorldPackSettings(true, true, true, true,
            WorldPackCatalog.packs().stream().filter(WorldPack::defaultEnabled).map(WorldPack::id).collect(
                java.util.stream.Collectors.toCollection(LinkedHashSet::new)),
            List.of());
    }

    public static WorldPackSettings load(ConfigurationSection root) {
        List<String> warnings = new ArrayList<>();
        ConfigurationSection section = root == null ? null : root.getConfigurationSection("world-packs");
        boolean download = true;
        boolean lootPatch = true;
        boolean densityPatch = true;
        boolean autoResetWorld = true;
        Set<String> packs = WorldPackCatalog.packs().stream().filter(WorldPack::defaultEnabled)
            .map(WorldPack::id).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (section != null) {
            download = section.getBoolean("download", true);
            lootPatch = section.getBoolean("loot-patch", true);
            densityPatch = section.getBoolean("density-patch", true);
            autoResetWorld = section.getBoolean("first-run.auto-reset-world", true);
            ConfigurationSection toggles = section.getConfigurationSection("packs");
            if (toggles != null) {
                List<String> unknown = new ArrayList<>();
                for (String key : toggles.getKeys(false)) {
                    String id = key.trim().toLowerCase(Locale.ROOT);
                    if (WorldPackCatalog.byId(id).isEmpty()) {
                        unknown.add(key);
                        continue;
                    }
                    if (toggles.getBoolean(key, true)) {
                        packs.add(id);
                    } else {
                        packs.remove(id);
                    }
                }
                if (!unknown.isEmpty()) {
                    warnings.add("world-packs.packs has unknown ids: " + String.join(", ", unknown));
                }
            }
        }
        if (packs.contains(WorldPackCatalog.CLIFFTREE)) {
            if (packs.remove(WorldPackCatalog.TERRALITH)) {
                warnings.add("clifftree replaces the overworld generator; terralith was turned off");
            }
            if (packs.remove(WorldPackCatalog.TERRATONIC)) {
                warnings.add("clifftree replaces the overworld generator; terratonic was turned off");
            }
        }
        if (packs.contains(WorldPackCatalog.TERRATONIC) && !packs.contains(WorldPackCatalog.TERRALITH)) {
            packs.remove(WorldPackCatalog.TERRATONIC);
            warnings.add("terratonic needs terralith; terratonic was turned off");
        }
        return new WorldPackSettings(download, lootPatch, densityPatch, autoResetWorld, packs, warnings);
    }

    public boolean enabled(String packId) {
        return enabledPacks.contains(packId);
    }

    /** Marker component: changing any patch switch forces a local re-patch even when the archive did not change. */
    public String patchSignature() {
        return "loot=" + lootPatch + ";density=" + densityPatch + ";packs=" + String.join(",", enabledPacks);
    }
}

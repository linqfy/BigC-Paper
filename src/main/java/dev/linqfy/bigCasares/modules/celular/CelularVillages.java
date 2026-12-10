package dev.linqfy.bigCasares.modules.celular;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.generator.structure.GeneratedStructure;
import org.bukkit.generator.structure.Structure;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The "this village already gave its phone" flag lives in the village's own persistent data, inside the world. */
final class CelularVillages {

    private static final Set<Structure> VANILLA_VILLAGES = Set.of(
        Structure.VILLAGE_PLAINS, Structure.VILLAGE_DESERT, Structure.VILLAGE_SAVANNA,
        Structure.VILLAGE_SNOWY, Structure.VILLAGE_TAIGA);

    /** World-pack villages that still use the village loot tables but are custom structures. */
    private static final List<String> EXTRA_VILLAGE_IDS = List.of(
        "terralith:fortified_village",
        "terralith:fortified_desert_village");

    private final NamespacedKey gaveKey;
    private final Set<Structure> villages;

    CelularVillages(Plugin plugin) {
        this.gaveKey = new NamespacedKey(plugin, "celular_village_phone");
        Set<Structure> known = new HashSet<>(VANILLA_VILLAGES);
        for (String id : EXTRA_VILLAGE_IDS) {
            NamespacedKey key = NamespacedKey.fromString(id);
            Structure structure = key == null ? null : Registry.STRUCTURE.get(key);
            if (structure != null) {
                known.add(structure);
            }
        }
        this.villages = Set.copyOf(known);
    }

    Optional<GeneratedStructure> villageAt(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return Optional.empty();
        }
        return world.getStructures(location.getBlockX() >> 4, location.getBlockZ() >> 4).stream()
            .filter(structure -> villages.contains(structure.getStructure()))
            .filter(structure -> structure.getBoundingBox().clone().expand(1).contains(location.toVector()))
            .findFirst();
    }

    boolean alreadyGave(GeneratedStructure village) {
        return village.getPersistentDataContainer().has(gaveKey, PersistentDataType.BYTE);
    }

    void markGave(GeneratedStructure village) {
        village.getPersistentDataContainer().set(gaveKey, PersistentDataType.BYTE, (byte) 1);
    }
}

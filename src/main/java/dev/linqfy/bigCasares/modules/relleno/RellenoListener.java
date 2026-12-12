package dev.linqfy.bigCasares.modules.relleno;

import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.LootGenerateEvent;

import java.util.concurrent.ThreadLocalRandom;

/** Mete el relleno en los cofres de las estructuras cuando se generan (la primera vez que alguien los abre). */
final class RellenoListener implements Listener {

    private final RellenoLoot loot;
    private final RellenoItems items;

    RellenoListener(RellenoLoot loot, RellenoItems items) {
        this.loot = loot;
        this.items = items;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLootGenerate(LootGenerateEvent event) {
        if (event.isPlugin() || event.getInventoryHolder() == null || event.getLootTable() == null) {
            return;
        }
        NamespacedKey table = event.getLootTable().getKey();
        if (!RellenoLoot.isStructureChest(table.getNamespace(), table.getKey())) {
            return;
        }
        for (RellenoItem item : loot.roll(ThreadLocalRandom.current())) {
            event.getLoot().add(items.create(item, 1));
        }
    }
}

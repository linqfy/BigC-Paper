package dev.linqfy.bigCasares.modules.alexscaves.integration;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.modules.netheritequest.BossSoulItem;
import dev.linqfy.bigCasares.modules.netheritequest.BossSoulRanking;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestModule;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The souls of the module's bosses: the plugin's "Alma de Boss" (it activates the netherite quests), each one an
 * object of its boss with its own texture (resourcepack/java/assets/alexscaves/textures/item/soul_*.png, drawn by
 * {@code tools/alexscaves/boss_soul_textures.py}). The top three damage dealers get it, but each player only once
 * per boss ({@link BossSoulLedger}): a boss that comes back easily cannot be farmed for souls.
 */
public final class BossSouls {
    /** One boss's soul: the boss's name in the souls and the object the soul is. */
    record Soul(String bossName, String object) {
        NamespacedKey itemModel(String bossId) {
            return new NamespacedKey("alexscaves", "soul_" + bossId);
        }
    }

    static final Map<String, Soul> SOULS = Map.of(
        "luxtructosaurus", new Soul("Luxtruyesaurio", "Hueso de dinosaurio"),
        "tremorzilla", new Soul("Temblorzilla", "Espina radiactiva"),
        "hullbreaker", new Soul("Rompecascos", "Diente podrido"),
        "forsaken", new Soul("Olvidademonio", "Garra olvidada"));

    private final Plugin plugin;
    private final BossSoulLedger ledger;

    private BossSouls(Plugin plugin, BossSoulLedger ledger) {
        this.plugin = plugin;
        this.ledger = ledger;
    }

    /** The souls of the server's plugin, their looks registered with the netherite quests; null for another plugin. */
    public static BossSouls of(Plugin plugin, BukkitRuntimeRegistrations registrations) {
        if (!(plugin instanceof BigCasares)) {
            return null;
        }
        registrations.ownCleanup("alexs-caves-soul-models", () -> SOULS.keySet().forEach(BossSoulItem::unregisterModel));
        SOULS.forEach((bossId, soul) ->
            BossSoulItem.registerAppearance(bossId, new BossSoulItem.Appearance(soul.itemModel(bossId), soul.object())));
        return new BossSouls(plugin, new BossSoulLedger(new File(plugin.getDataFolder(), BossSoulLedger.FILE),
            plugin.getLogger()));
    }

    /**
     * A boss died in combat: its top three damage dealers who never got its soul get one now; the others are told
     * they already have it. Nothing while the netherite quests are off (the souls are theirs).
     */
    void award(String bossId, Map<UUID, Double> damage) {
        Soul soul = SOULS.get(bossId);
        if (soul == null || !(plugin instanceof BigCasares bigCasares)) {
            return;
        }
        NetheriteQuestModule quests = bigCasares.getNetheriteQuestModule();
        if (quests == null || !quests.isEnabled()) {
            return;
        }
        List<UUID> first = new ArrayList<>();
        for (UUID player : BossSoulRanking.topThree(damage)) {
            if (ledger.claim(player, bossId)) {
                first.add(player);
            } else if (ledger.has(player, bossId)) {
                Player online = plugin.getServer().getPlayer(player);
                if (online != null) {
                    online.sendMessage("§7Ya tenés el §5Alma de " + soul.bossName() + "§7: este jefe no te da otra.");
                }
            }
        }
        if (!first.isEmpty()) {
            quests.awardBossSouls(bossId, soul.bossName(), first);
        }
    }
}

package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/** Whether inventory-delivery tasks may operate on the player's real inventory. */
public final class AuthReadiness {
    private AuthReadiness() {
    }

    public static boolean ready(Plugin plugin, Player player) {
        return ready(plugin, player, null);
    }

    public static boolean ready(Plugin plugin, Player player, InventoryCustody self) {
        return ready(plugin.getServer(), player.getUniqueId(), awaitingAuthentication(plugin, player), self);
    }

    public static boolean requireReady(Plugin plugin, Player player) {
        return requireReady(plugin, player, null);
    }

    public static boolean requireReady(Plugin plugin, Player player, InventoryCustody self) {
        if (ready(plugin, player, self)) {
            return true;
        }
        player.sendMessage("§cEsperá a que tu inventario vuelva a estar disponible.");
        return false;
    }

    public static boolean awaitingAuthentication(Plugin plugin, Player player) {
        if (plugin instanceof BigCasares bigCasares) {
            AuthModule auth = bigCasares.getAuthModule();
            return auth != null && auth.isPending(player);
        }
        return false;
    }

    static boolean ready(Server server, UUID playerId, boolean authPending) {
        return ready(server, playerId, authPending, null);
    }

    static boolean ready(Server server, UUID playerId, boolean authPending, InventoryCustody self) {
        return !authPending && !InventoryCore.ownedByOther(server, playerId, self);
    }

}

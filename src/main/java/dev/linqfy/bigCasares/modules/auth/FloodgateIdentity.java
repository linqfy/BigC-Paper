package dev.linqfy.bigCasares.modules.auth;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.lang.reflect.Method;
import java.util.UUID;

/** Uses optional Floodgate authentication without treating Geyser transport as identity proof. */
record FloodgateIdentity(Object api, Method playerCheck, Method playerPrefix) {

    static FloodgateIdentity load(PluginManager plugins) {
        Plugin floodgate = plugins.getPlugin("floodgate");
        if (floodgate != null && floodgate.isEnabled()) {
            try {
                Class<?> type = Class.forName("org.geysermc.floodgate.api.FloodgateApi", true,
                    floodgate.getClass().getClassLoader());
                return new FloodgateIdentity(type.getMethod("getInstance").invoke(null),
                    type.getMethod("isFloodgatePlayer", UUID.class), type.getMethod("getPlayerPrefix"));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                // Without Floodgate proof, the account uses the usual login flow.
            }
        }
        return new FloodgateIdentity(null, null, null);
    }

    boolean verifies(UUID id, String name) {
        if (api == null) {
            return false;
        }
        try {
            return playerPrefix.invoke(api) instanceof String prefix && hasDistinctPrefix(name, prefix)
                && Boolean.TRUE.equals(playerCheck.invoke(api, id));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    static boolean hasDistinctPrefix(String name, String prefix) {
        return !prefix.isBlank() && !prefix.matches("[a-zA-Z0-9_]+") && name.startsWith(prefix);
    }
}

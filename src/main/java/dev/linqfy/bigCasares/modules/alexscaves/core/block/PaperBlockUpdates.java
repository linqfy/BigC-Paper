package dev.linqfy.bigCasares.modules.alexscaves.core.block;

import org.bukkit.plugin.Plugin;

/** Consults Paper's running configuration, so editing the YAML alone cannot enable unsafe carriers. */
public record PaperBlockUpdates(boolean noteBlocksFrozen, boolean tripwireFrozen, boolean chorusFrozen) {
    public static PaperBlockUpdates current(Plugin plugin) {
        try {
            Class<?> global = Class.forName("io.papermc.paper.configuration.GlobalConfiguration");
            Object updates = global.getField("blockUpdates").get(global.getMethod("get").invoke(null));
            Class<?> type = updates.getClass();
            return new PaperBlockUpdates(type.getField("disableNoteblockUpdates").getBoolean(updates),
                type.getField("disableTripwireUpdates").getBoolean(updates),
                type.getField("disableChorusPlantUpdates").getBoolean(updates));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            plugin.getLogger().warning("[AlexsCaves] No se pudo consultar block-updates de Paper: " + failure);
            return new PaperBlockUpdates(false, false, false);
        }
    }

    public boolean shapedBasesActive() {
        return tripwireFrozen && chorusFrozen;
    }
}

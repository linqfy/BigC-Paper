package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;

/** Objetos de relleno que aparecen, raros, en los cofres de las estructuras del mundo. */
public final class RellenoModule implements PluginModule {

    public static final String MODULE_ID = "relleno";

    private final BigCasares plugin;
    private RuntimeRegistrationScope compatibilityScope;

    public RellenoModule(BigCasares plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return MODULE_ID;
    }

    @Override
    public void onEnable() {
        RuntimeRegistrationScope scope = new RuntimeRegistrationScope();
        compatibilityScope = scope;
        onEnable(scope);
    }

    @Override
    public void onEnable(RuntimeRegistrationScope scope) {
        if (plugin == null) {
            return;
        }
        RellenoSettings settings = RellenoSettings.from(plugin.getConfig());
        RellenoItems items = new RellenoItems(plugin);
        BukkitRuntimeRegistrations registrations = new BukkitRuntimeRegistrations(plugin, scope);
        registrations.registerListener("relleno-loot", new RellenoListener(new RellenoLoot(settings), items));

        RellenoViajeSettings viajeSettings = RellenoViajeSettings.from(plugin.getConfig());
        RellenoViaje viaje = new RellenoViaje(items, viajeSettings, plugin::resolvePlayerPlatform,
            RellenoViaje::effects, Player::showTitle);
        registrations.registerListener("relleno-porro", viaje);
        registrations.registerListener("relleno-libro", RellenoLibro.create(items, plugin.getConfig()));
        registrations.scheduleRepeating("relleno-porro-caras", () -> viaje.tick(plugin.getServer()::getPlayer), 1L, 1L);

        PluginCommand pluginCommand = plugin.getCommand("relleno");
        if (pluginCommand == null) {
            throw new IllegalStateException("Required command is not declared: relleno");
        }
        RellenoCommand command = new RellenoCommand(plugin.getServer(), items);
        registrations.bindCommand("relleno-command", pluginCommand, command, command);
        plugin.getLogger().info("[Relleno] Module enabled: " + RellenoItem.values().length + " items, "
            + Math.round(settings.chestChance() * 100) + "% per structure chest, max " + settings.maxPerChest() + ".");
    }

    @Override
    public void onDisable() {
        RuntimeRegistrationScope scope = compatibilityScope;
        compatibilityScope = null;
        if (scope != null) {
            scope.close();
        }
    }
}

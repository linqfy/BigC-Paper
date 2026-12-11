package dev.linqfy.bigCasares.modules.inventoryhistory;

import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.auth.AuthReadiness;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Reason;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

public final class InventoryHistoryModule implements PluginModule {
    private final JavaPlugin plugin;
    private RuntimeRegistrationScope compatibilityScope;

    public InventoryHistoryModule(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return "inventory-history";
    }

    @Override
    public void onEnable() {
        RuntimeRegistrationScope scope = new RuntimeRegistrationScope();
        compatibilityScope = scope;
        onEnable(scope);
    }

    @Override
    public void onEnable(RuntimeRegistrationScope scope) {
        var command = plugin.getCommand("invhistory");
        if (command == null) {
            throw new IllegalStateException("Required command is not declared: invhistory");
        }
        var registrations = new BukkitRuntimeRegistrations(plugin, scope);
        var server = plugin.getServer();
        var persistence = registrations.ownCloseable("inventory-history-persistence",
            new AsyncPersistence("BigCasares-InvHistory-IO"));
        Executor mainThread = AsyncPersistence.mainThread(plugin, scope);
        var store = new InventoryHistoryStore(plugin.getDataFolder().toPath().resolve("data/inventory-history"));
        AtomicReference<InventoryCustody> selfCustody = new AtomicReference<>();
        var service = new InventoryHistoryService(store, Clock.systemUTC(), plugin.getLogger(),
            player -> AuthReadiness.ready(plugin, player, selfCustody.get()),
            new NamespacedKey(plugin, "inventory_history_restore"), persistence, mainThread);
        selfCustody.set(service);

        var services = server.getServicesManager();
        services.register(InventoryCustody.class, service, plugin, ServicePriority.Normal);
        try {
            registrations.ownCleanup("inventory-history-custody",
                () -> services.unregister(InventoryCustody.class, service));
        } catch (RuntimeException | Error failure) {
            services.unregister(InventoryCustody.class, service);
            throw failure;
        }

        registrations.ownCloseable("inventory-history-core", InventoryCore.observeReplacements((player, replacement) ->
            service.record(player, replacement == InventoryCore.Replacement.CLEAR ? Reason.BEFORE_CLEAR : Reason.BEFORE_REPLACE)));
        registrations.registerListener("inventory-history-death", new DeathListener(service));
        var preview = registrations.registerListener("inventory-history-preview", new InventoryHistoryPreview(server));
        registrations.ownCloseable("inventory-history-close-previews", preview);
        var handler = new InventoryHistoryCommand(server, service, preview, mainThread);
        registrations.bindCommand("inventory-history-command", command, handler, handler);
    }

    @Override
    public void onDisable() {
        RuntimeRegistrationScope scope = compatibilityScope;
        compatibilityScope = null;
        if (scope != null) {
            scope.close();
        }
    }

    private record DeathListener(InventoryHistoryService service) implements Listener {
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onDeath(PlayerDeathEvent event) {
            service.record(event.getEntity(), Reason.PRE_DEATH);
        }
    }
}

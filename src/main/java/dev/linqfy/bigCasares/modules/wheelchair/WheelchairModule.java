package dev.linqfy.bigCasares.modules.wheelchair;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.model.BetterModelAssetInstaller;
import dev.linqfy.bigCasares.platform.ClientPlatform;
import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.bukkit.event.BukkitEventApplication;
import kr.toxicity.model.api.event.CreateEntityTrackerEvent;
import kr.toxicity.model.api.event.ModelEventListener;
import org.bukkit.NamespacedKey;

/** La Silla de Ruedas: se coloca en el piso, anda más rápido que cualquier caballo y cada salto es un backflip. */
public final class WheelchairModule implements PluginModule {

    public static final String MODULE_ID = "wheelchair";
    /** Después del arranque BetterModel todavía puede estar cargando: se reinstalan los modelos. */
    private static final long DELAYED_MODEL_INSTALL_TICKS = 60L;

    private final BigCasares plugin;
    private RuntimeRegistrationScope compatibilityScope;

    public WheelchairModule(BigCasares plugin) {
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
        BukkitRuntimeRegistrations registrations = new BukkitRuntimeRegistrations(plugin, scope);
        WheelchairItem item = new WheelchairItem(
            plugin.getCustomItemRegistry(), new NamespacedKey(plugin, WheelchairItem.ID));
        plugin.getCustomItemRegistry().register(item);
        scope.register("wheelchair-item", () -> plugin.getCustomItemRegistry().unregister(WheelchairItem.ID));

        FlipGhosts ghosts = FlipGhosts.bukkit(plugin);
        ghosts.recover();
        WheelchairModels models = new WheelchairModels(
            player -> plugin.resolvePlayerPlatform(player) != ClientPlatform.BEDROCK, plugin.getLogger(),
            new WheelchairSkins(), ghosts);
        // antes de instalar los modelos: al recargarse, BetterModel rearma las sillas que ya están cargadas
        ModelEventListener created = BetterModel.eventBus().subscribe(
            BukkitEventApplication.of(plugin), CreateEntityTrackerEvent.class, models::onCreated);
        scope.register("wheelchair-model-events", created::unregister);
        BetterModelAssetInstaller.installWheelchairModels(plugin);

        WheelchairRuntime runtime = new WheelchairRuntime(
            new NamespacedKey(plugin, WheelchairItem.ID),
            new NamespacedKey(plugin, WheelchairRuntime.CUSTOM_ENTITY_KEY),
            item::matches, () -> item.createItemStack(1), WheelchairSettings.load(plugin.getConfig()), models,
            new BukkitWheelchairPlatform(), plugin.getLogger());
        registrations.ownCleanup("wheelchair-runtime", runtime::shutdown);
        registrations.registerListener("wheelchair-listener", new WheelchairListener(runtime,
            task -> plugin.getServer().getScheduler().runTask(plugin, registrations.guard(task))));
        registrations.scheduleDelayed("wheelchair-model-reinstall", () -> {
            ghosts.recover();
            BetterModelAssetInstaller.installWheelchairModels(plugin);
            runtime.trackLoaded();
        }, DELAYED_MODEL_INSTALL_TICKS);
        registrations.scheduleRepeating("wheelchair-drive", runtime::tick, 1L, 1L);
        runtime.trackLoaded();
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

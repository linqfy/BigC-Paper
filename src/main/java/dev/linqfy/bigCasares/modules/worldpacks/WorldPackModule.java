package dev.linqfy.bigCasares.modules.worldpacks;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * {@code world-packs}: installs the pinned Stardust Labs world-generation datapacks and
 * applies the server-local progression patches. It runs inside the existing module
 * lifecycle; the packs are fetched at runtime because their license forbids bundling.
 */
public final class WorldPackModule implements PluginModule {

    public static final String MODULE_ID = "world-packs";
    private static final Object WORLD_PACK_INSTALLATION = new Object();

    private final JavaPlugin plugin;
    private RuntimeRegistrationScope compatibilityScope;
    private WorldPackSettings settings;
    private WorldPackInstaller installer;
    private WorldPackInstaller.InstallReport lastReport;
    private Path levelDirectory;
    private BukkitRuntimeRegistrations registrations;
    private ExecutorService worker;
    private boolean installing;

    public WorldPackModule(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() {
        return MODULE_ID;
    }

    @Override
    public void onEnable() {
        RuntimeRegistrationScope scope = new RuntimeRegistrationScope();
        this.compatibilityScope = scope;
        onEnable(scope);
    }

    @Override
    public void onEnable(RuntimeRegistrationScope scope) {
        WorldPackSettings loaded = WorldPackSettings.load(plugin.getConfig());
        loaded.warnings().forEach(warning -> plugin.getLogger().warning("[WorldPacks] " + warning));
        this.settings = loaded;
        this.levelDirectory = plugin.getServer().getLevelDirectory();
        this.installer = new WorldPackInstaller(
            WorldPackCatalog.packs(),
            loaded,
            new HttpWorldPackDownloader(),
            new WorldPackPatcher(loaded.lootPatch(), loaded.densityPatch()),
            Clock.systemUTC(),
            plugin.getLogger()
        );
        PluginCommand command = plugin.getCommand("worldpacks");
        if (command == null) {
            throw new IllegalStateException("Required command is not declared: worldpacks");
        }
        registrations = new BukkitRuntimeRegistrations(plugin, scope);
        worker = Executors.newSingleThreadExecutor(task -> Thread.ofPlatform()
            .name("bigcasares-world-packs").daemon().unstarted(task));
        registrations.ownCleanup("world-packs-worker", worker::shutdownNow);
        WorldPackCommand executor = new WorldPackCommand(this);
        registrations.bindCommand("world-packs-command", command, executor, executor);
        if (loaded.lootPatch()) {
            registrations.registerListener("world-packs-loot-guard", new WorldPackLootGuard());
        }
        scope.register("world-packs-state", this::clearRuntimeState);
        installAsync(report -> {});
    }

    @Override
    public void onDisable() {
        RuntimeRegistrationScope scope = compatibilityScope;
        compatibilityScope = null;
        if (scope != null) {
            scope.close();
        }
        clearRuntimeState();
    }

    private void clearRuntimeState() {
        settings = null;
        installer = null;
        lastReport = null;
        levelDirectory = null;
        registrations = null;
        worker = null;
        installing = false;
    }

    private void activateFreshWorld(FirstRunWorldSetup setup, FirstRunWorldSetup.Prepared prepared) {
        if (prepared == null || !plugin.getServer().getOnlinePlayers().isEmpty()) return;
        try {
            if (setup.activate(prepared)) restartForFreshWorld();
        } catch (IOException failure) {
            plugin.getLogger().severe("[WorldPacks] Could not prepare the first-run world: "
                + failure.getMessage());
        }
    }

    private void restartForFreshWorld() {
        plugin.getLogger().warning("[WorldPacks] Restarting for the first-run world reset.");
        try {
            plugin.getServer().restart();
        } catch (RuntimeException failure) {
            plugin.getLogger().warning("[WorldPacks] Automatic restart is unavailable ("
                + failure.getMessage() + "); stopping. Start the server again to generate the new world.");
            plugin.getServer().shutdown();
        }
    }

    boolean installAsync(Consumer<WorldPackInstaller.InstallReport> completion) {
        WorldPackInstaller current = installer;
        Path level = levelDirectory;
        if (worker == null || installing) return false;
        var server = plugin.getServer();
        var logger = plugin.getLogger();
        var directory = plugin.getDataFolder().toPath();
        var owner = registrations;
        var loaded = settings;
        boolean stageFreshWorld = loaded.autoResetWorld() && server.getOnlinePlayers().isEmpty();
        installing = true;
        worker.execute(() -> {
            WorldPackInstaller.InstallReport report;
            FirstRunWorldSetup.Prepared prepared = null;
            FirstRunWorldSetup setup = new FirstRunWorldSetup(directory, logger, Clock.systemUTC());
            synchronized (WORLD_PACK_INSTALLATION) {
                if (Thread.currentThread().isInterrupted()) return;
                report = install(current, level, directory);
                if (stageFreshWorld) {
                    try {
                        prepared = setup.stage(level, report.readyForNewWorld(loaded));
                    } catch (IOException failure) {
                        logger.warning("[WorldPacks] Could not stage the fresh world: " + failure.getMessage());
                    }
                }
            }
            if (Thread.currentThread().isInterrupted() || !plugin.isEnabled()) return;
            FirstRunWorldSetup.Prepared preparedWorld = prepared;
            owner.scheduleImmediate("world-packs-install-result", () -> {
                installing = false;
                lastReport = report;
                logReport(report);
                completion.accept(report);
                refreshResourcePack(report);
                activateFreshWorld(setup, preparedWorld);
            });
        });
        return true;
    }

    private WorldPackInstaller.InstallReport install(WorldPackInstaller current, Path level, Path directory) {
        try {
            return current.install(level, directory);
        } catch (RuntimeException failure) {
            plugin.getLogger().severe("[WorldPacks] Installation failed: " + failure.getMessage());
            return new WorldPackInstaller.InstallReport(List.of(
                new WorldPackInstaller.PackResult("world-packs", WorldPackInstaller.Outcome.FAILED,
                    level.resolve("datapacks"), failure.getClass().getSimpleName() + ": " + failure.getMessage())));
        }
    }

    private void refreshResourcePack(WorldPackInstaller.InstallReport report) {
        if (!report.changed()) {
            return;
        }
        if (plugin instanceof BigCasares bigCasares) {
            var resourcePack = bigCasares.getResourcePackModule();
            if (resourcePack != null) {
                resourcePack.reloadPack();
            }
        }
    }

    private void logReport(WorldPackInstaller.InstallReport report) {
        for (WorldPackInstaller.PackResult result : report.results()) {
            switch (result.outcome()) {
                case INSTALLED, UPDATED -> plugin.getLogger().info("[WorldPacks] " + result.id()
                    + ": " + result.outcome().name().toLowerCase() + " at " + result.directory());
                case REMOVED -> plugin.getLogger().info("[WorldPacks] " + result.id() + ": removed (moved to backups)");
                case FAILED -> plugin.getLogger().severe("[WorldPacks] " + result.id() + ": " + result.detail());
                default -> {
                }
            }
        }
        if (report.restartRequired()) {
            plugin.getLogger().warning("[WorldPacks] Datapacks changed; world generation is only read at startup.");
        }
    }

    WorldPackSettings settings() {
        return settings;
    }

    WorldPackInstaller.InstallReport lastReport() {
        return lastReport;
    }

    Path levelDirectory() {
        return levelDirectory;
    }

    boolean installedMarker(String packId) {
        Path level = levelDirectory;
        if (level == null) {
            return false;
        }
        return WorldPackCatalog.byId(packId)
            .map(pack -> Files.isRegularFile(level.resolve("datapacks").resolve(pack.folder())
                .resolve(WorldPackInstaller.MARKER_FILE)))
            .orElse(false);
    }
}

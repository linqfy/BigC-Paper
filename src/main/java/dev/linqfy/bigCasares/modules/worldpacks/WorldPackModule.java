package dev.linqfy.bigCasares.modules.worldpacks;

import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;

/**
 * {@code world-packs}: installs the pinned Stardust Labs world-generation datapacks and
 * applies the server-local progression patches. It runs inside the existing module
 * lifecycle; the packs are fetched at runtime because their license forbids bundling.
 */
public final class WorldPackModule implements PluginModule {

    public static final String MODULE_ID = "world-packs";

    private final JavaPlugin plugin;
    private RuntimeRegistrationScope compatibilityScope;
    private WorldPackSettings settings;
    private WorldPackInstaller installer;
    private WorldPackInstaller.InstallReport lastReport;
    private Path levelDirectory;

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
        this.lastReport = installNow();

        BukkitRuntimeRegistrations registrations = new BukkitRuntimeRegistrations(plugin, scope);
        PluginCommand command = plugin.getCommand("worldpacks");
        if (command == null) {
            throw new IllegalStateException("Required command is not declared: worldpacks");
        }
        WorldPackCommand executor = new WorldPackCommand(this);
        registrations.bindCommand("world-packs-command", command, executor, executor);
        if (loaded.lootPatch()) {
            registrations.registerListener("world-packs-loot-guard", new WorldPackLootGuard());
        }
        maybeResetFirstWorld(registrations, loaded);
        scope.register("world-packs-state", this::clearRuntimeState);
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
    }

    private void maybeResetFirstWorld(BukkitRuntimeRegistrations registrations, WorldPackSettings loaded) {
        if (!loaded.autoResetWorld()) {
            return;
        }
        FirstRunWorldSetup setup = new FirstRunWorldSetup(
            plugin.getDataFolder().toPath(), plugin.getLogger(), Clock.systemUTC());
        try {
            boolean installedNow = lastReport != null && lastReport.changed();
            if (!setup.prepare(levelDirectory, installedNow)) {
                return;
            }
            registrations.scheduleDelayed("world-packs-first-run-restart", this::restartForFreshWorld, 20L);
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

    WorldPackInstaller.InstallReport installNow() {
        WorldPackInstaller current = installer;
        Path level = levelDirectory;
        if (current == null || level == null) {
            return new WorldPackInstaller.InstallReport(java.util.List.of());
        }
        try {
            WorldPackInstaller.InstallReport report = current.install(level, plugin.getDataFolder().toPath());
            this.lastReport = report;
            logReport(report);
            return report;
        } catch (RuntimeException failure) {
            plugin.getLogger().severe("[WorldPacks] Installation failed: " + failure.getMessage());
            return new WorldPackInstaller.InstallReport(java.util.List.of(
                new WorldPackInstaller.PackResult("world-packs", WorldPackInstaller.Outcome.FAILED,
                    level.resolve("datapacks"), failure.getClass().getSimpleName() + ": " + failure.getMessage())));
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

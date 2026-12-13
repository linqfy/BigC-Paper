package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.tideframe.NativeMenus;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;

/**
 * The player market behind {@code /ah} (fixed-price listings) and the live auction behind {@code /subastas} (admin
 * lots, bids, one lot at a time), both paid in the server's Vault currency and sharing one claim box.
 * State lives in {@code data/auction-house.yml} and {@code data/live-auction.yml}.
 */
public final class AuctionHouseModule implements PluginModule {

    public static final String MODULE_ID = "auction-house";
    static final String COMMAND = "ah";
    static final String LIVE_COMMAND = "subastas";
    private static final long EXPIRY_CHECK_TICKS = 20L * 60;

    private final BigCasares plugin;
    private RuntimeRegistrationScope compatibilityScope;
    private AuctionHouseService<ItemStack> service;
    private NativeMenus nativeMenus;
    private AuctionHouseController controller;
    private AuctionBank bank;
    private Clock clock;
    private AuctionPanels panels;
    private LiveAuctionController liveController;

    public AuctionHouseModule(BigCasares plugin) {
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
        PluginCommand command = plugin.getCommand(COMMAND);
        if (command == null) {
            throw new IllegalStateException("Required command is not declared: " + COMMAND);
        }
        PluginCommand liveCommand = plugin.getCommand(LIVE_COMMAND);
        if (liveCommand == null) {
            throw new IllegalStateException("Required command is not declared: " + LIVE_COMMAND);
        }
        BukkitRuntimeRegistrations registrations = new BukkitRuntimeRegistrations(plugin, scope);
        Economy economy = resolveEconomy();
        if (economy == null) {
            plugin.getLogger().warning("[AuctionHouse] Vault or an economy provider is missing; /ah stays closed.");
            CommandExecutor closed = (sender, ignored, label, args) -> {
                sender.sendMessage("§cEl mercado de jugadores no está disponible.");
                return true;
            };
            registrations.bindCommand("auction-house-command", command, closed, (sender, ignored, alias, args) -> List.of());
            registrations.bindCommand("live-auction-command", liveCommand, (sender, ignored, label, args) -> {
                sender.sendMessage("§cLas subastas no están disponibles.");
                return true;
            }, (sender, ignored, alias, args) -> List.of());
            return;
        }

        AsyncPersistence persistence = registrations.ownCloseable(
            "auction-house-persistence",
            new AsyncPersistence("bigcasares-auction-io")
        );
        AuctionHouseSettings settings = AuctionHouseSettings.load(plugin.getConfig());
        AuctionBank bank = new VaultAuctionBank(plugin.getServer(), economy);
        Clock clock = Clock.systemUTC();
        this.bank = bank;
        this.clock = clock;
        AuctionHouseService<ItemStack> created = new AuctionHouseService<>(settings, bank,
            new YamlAuctionStore(plugin.getDataFolder().toPath().resolve("data/auction-house.yml"), plugin.getLogger()),
            clock);
        AuctionHouseController controller = new AuctionHouseController(plugin, plugin.getServer(), created,
            new AuctionMenus(created, bank, clock), persistence, AsyncPersistence.mainThread(plugin, scope));
        this.controller = controller;
        attachPanels();
        registrations.ownCleanup("auction-house-panels", this::detachPanels);

        var services = plugin.getServer().getServicesManager();
        InventoryCustody custody = controller.custody();
        services.register(InventoryCustody.class, custody, plugin, ServicePriority.Normal);
        try {
            registrations.ownCleanup("auction-house-custody", () -> services.unregister(InventoryCustody.class, custody));
        } catch (RuntimeException | Error failure) {
            services.unregister(InventoryCustody.class, custody);
            throw failure;
        }
        registrations.ownCleanup("auction-house-service", () -> {
            controller.shutdown();
            service = null;
        });
        registrations.registerListener("auction-house-listener", new AuctionHouseListener(controller,
            action -> registrations.scheduleImmediate("auction-house-menu", action)));
        AuctionHouseCommand handler = new AuctionHouseCommand(controller);
        registrations.bindCommand("auction-house-command", command, handler, handler);
        registrations.scheduleRepeating("auction-house-expiry", created::expire, EXPIRY_CHECK_TICKS, EXPIRY_CHECK_TICKS);

        // The live auction: won lots, and lots an admin takes back, go to the market's claim box.
        LiveAuctionService<ItemStack> live = new LiveAuctionService<>(
            LiveAuctionSettings.load(plugin.getConfig(), plugin.getLogger()), bank,
            new YamlLiveAuctionStore(plugin.getDataFolder().toPath().resolve("data/live-auction.yml"), plugin.getLogger()),
            (player, item) -> created.addClaims(player, List.of(item)), clock, plugin.getLogger());
        liveController = new LiveAuctionController(plugin.getServer(), live, new LiveAuctionMenus(live, bank, clock),
            controller, clock, ZoneId.systemDefault(), new org.bukkit.NamespacedKey(plugin, "live_auction_deposit"),
            org.bukkit.entity.Player::sendActionBar);
        attachLivePanels();
        registrations.ownCleanup("live-auction", this::detachLive);
        registrations.registerListener("live-auction-listener", new LiveAuctionListener(liveController));
        LiveAuctionCommand liveHandler = new LiveAuctionCommand(liveController);
        registrations.bindCommand("live-auction-command", liveCommand, liveHandler, liveHandler);
        registrations.scheduleRepeating("live-auction-tick", liveController::tick, 20L, 20L);
        service = created;
        plugin.getLogger().info("[AuctionHouse] Module enabled with " + created.active().size() + " active listings.");
    }

    @Override
    public void onDisable() {
        RuntimeRegistrationScope scope = compatibilityScope;
        compatibilityScope = null;
        if (scope != null) {
            scope.close();
        }
        service = null;
    }

    /** Lets {@code /ah} open the full-screen panels of the tideframe-ui module; {@code null} keeps the chest menus. */
    public void configureNativeMenus(NativeMenus menus) {
        nativeMenus = menus;
        if (controller != null) attachPanels();
        if (liveController != null) attachLivePanels();
    }

    private void attachLivePanels() {
        liveController.panels(nativeMenus == null || plugin == null ? null
            : new LiveAuctionPanels(nativeMenus, liveController, bank, clock, ZoneId.systemDefault()));
    }

    /** The plugin or the module stops: a lot on the block goes back to the front of the queue, screens close. */
    private void detachLive() {
        if (liveController == null) return;
        liveController.service().shutdown();
        liveController.menus().closeAll();
        liveController.panels(null);
        liveController = null;
    }

    private void attachPanels() {
        if (panels != null) panels.close();
        panels = nativeMenus == null || plugin == null ? null : new AuctionPanels(plugin, nativeMenus, controller, bank, clock);
        controller.panels(panels);
    }

    private void detachPanels() {
        if (panels != null) panels.close();
        panels = null;
        if (controller != null) controller.panels(null);
        controller = null;
    }

    public boolean isOpen() {
        return service != null;
    }

    private Economy resolveEconomy() {
        if (plugin.getServer().getPluginManager().getPlugin("Vault") == null) {
            return null;
        }
        RegisteredServiceProvider<Economy> provider = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return provider == null ? null : provider.getProvider();
    }
}

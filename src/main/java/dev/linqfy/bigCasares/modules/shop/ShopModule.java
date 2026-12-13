package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.auth.AuthReadyEvent;
import dev.linqfy.bigCasares.modules.bounties.BountyEconomyGateway;
import dev.linqfy.bigCasares.modules.tideframe.MenuTitleStyle;
import dev.linqfy.bigCasares.modules.tideframe.NativeMenus;
import dev.linqfy.bigCasares.platform.ClientEntityPresentationRegistry;
import dev.linqfy.bigCasares.platform.ClientPlatform;
import dev.linqfy.bigCasares.platform.ClientPlatformGateway;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.ServicePriority;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

public final class ShopModule implements PluginModule {

    private final BigCasares plugin;

    private ShopCatalog catalog = new ShopCatalog(List.of());
    private ShopService service;
    private final InventoryCustody custody = playerId -> service != null && service.ownsInventory(playerId);
    private ShopEconomyGateway economyGateway;
    private ShopGuiController guiController;
    private NativeMenus nativeMenus;
    private NativeShop nativeShop;
    private ShopNpcFactory npcFactory;
    private ShopNpcListener npcListener;
    private final List<Entity> npcs = new ArrayList<>();
    private ClientPlatformGateway platformGateway = ignored -> ClientPlatform.JAVA;
    private BedrockFormSender bedrockFormSender;
    private final ShopFormGeneration formGeneration = new ShopFormGeneration();
    private boolean enabled;
    private AsyncPersistence persistence;
    private RuntimeRegistrationScope activeScope;
    private BukkitRuntimeRegistrations registrations;
    private RuntimeRegistrationScope compatibilityScope;
    private long runtimeResourceSequence;
    private long serviceGeneration;

    private volatile Supplier<MenuTitleStyle> menuTitleStyle = () -> MenuTitleStyle.PLAIN;

    public ShopModule(BigCasares plugin) {
        this.plugin = plugin;
    }

    /** How the Java shop menu titles look (the tideframe-ui module draws a background); plain titles by default. */
    public void configureMenuTitleStyle(Supplier<MenuTitleStyle> style) {
        this.menuTitleStyle = style == null ? () -> MenuTitleStyle.PLAIN : style;
    }

    @Override
    public String getId() {
        return "entity-shop-system";
    }

    @Override
    public void onEnable() {
        RuntimeRegistrationScope scope = new RuntimeRegistrationScope();
        this.compatibilityScope = scope;
        onEnable(scope);
    }

    @Override
    public void onEnable(RuntimeRegistrationScope scope) {
        if (plugin == null) {
            return;
        }
        this.activeScope = scope;
        this.registrations = new BukkitRuntimeRegistrations(plugin, scope);
        this.persistence = registrations.ownCloseable("shop-persistence", new AsyncPersistence("bigcasares-shop-io"));
        var services = plugin.getServer().getServicesManager();
        services.register(InventoryCustody.class, custody, plugin, ServicePriority.Normal);
        try {
            scope.register("shop-inventory-custody", () -> services.unregister(InventoryCustody.class, custody));
        } catch (RuntimeException | Error failure) {
            services.unregister(InventoryCustody.class, custody);
            throw failure;
        }
        scope.register("module-state", this::clearRuntimeState);
        registrations.registerListener("shop-recovery-listener", new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onJoin(PlayerJoinEvent event) {
                recoverPlayer(event.getPlayer());
            }

            @EventHandler(priority = EventPriority.MONITOR)
            public void onAuthReady(AuthReadyEvent event) {
                recoverPlayer(event.player());
            }
        });
        plugin.saveResource("shop.yml", false);
        reload();
    }

    @Override
    public void onDisable() {
        serviceGeneration++;
        enabled = false;
        closeNativeShop();
        formGeneration.invalidate();
        if (service != null) {
            service.beginShutdown();
        }
        if (persistence != null) {
            persistence.drain(Duration.ofSeconds(10));
        }
        if (guiController != null) {
            guiController.closeAll();
            HandlerList.unregisterAll(guiController);
        }
        if (npcListener != null) {
            HandlerList.unregisterAll(npcListener);
            npcListener = null;
        }
        despawnNpcs();
        RuntimeRegistrationScope scope = compatibilityScope;
        compatibilityScope = null;
        if (scope != null) {
            scope.close();
        }
    }

    public BigCasares plugin() {
        return plugin;
    }

    public ShopService service() {
        return service;
    }

    public void reload() {
        long generation = ++serviceGeneration;
        enabled = false;
        closeNativeShop();
        formGeneration.invalidate();
        if (service != null) {
            service.beginShutdown();
        }
        if (persistence != null && !persistence.drain(Duration.ofSeconds(10))) {
            throw new IllegalStateException("Shop persistence is still draining");
        }
        Economy economy = BountyEconomyGateway.resolveOrThrow(plugin);
        File file = new File(plugin.getDataFolder(), "shop.yml");
        YamlConfiguration configuration = YamlConfiguration.loadConfiguration(file);
        this.catalog = new ShopCatalogLoader().load(configuration);
        this.economyGateway = new ShopEconomyGateway(plugin, economy);
        ShopTransactionStore transactionStore = new ShopTransactionStore(
            plugin.getDataFolder().toPath().resolve("data").resolve("shop-transactions.yml"),
            plugin.getLogger()
        );
        var serverThread = AsyncPersistence.mainThread(plugin, activeScope);
        this.service = new ShopService(
            new ShopItemResolver(plugin.getCustomItemRegistry()),
            economyGateway,
            plugin::enforceInventoryLimits,
            plugin,
            transactionStore,
            persistence == null ? AsyncPersistence.direct() : persistence,
            task -> serverThread.execute(() -> {
                if (serviceGeneration == generation) task.run();
            }), custody
        );
        if (guiController != null) {
            guiController.closeAll();
            HandlerList.unregisterAll(guiController);
        }
        this.guiController = new ShopGuiController(this, catalog, service, () -> menuTitleStyle.get());
        if (nativeMenus != null) {
            nativeShop = new NativeShop(plugin, nativeMenus, catalog, service, economyGateway, this::openClassicCategory);
        }
        ShopGuiController ownedGuiController = guiController;
        registrations.registerListener(nextResourceId("shop-gui-listener"), ownedGuiController);
        registrations.ownCleanup(nextResourceId("shop-gui-windows"), ownedGuiController::closeAll);
        if (npcListener != null) {
            HandlerList.unregisterAll(npcListener);
        }
        despawnNpcs();
        this.npcFactory = new ShopNpcFactory(plugin);
        this.npcListener = new ShopNpcListener(npcFactory, this::openNpcShop);
        registrations.registerListener(nextResourceId("shop-npc-listener"), npcListener);
        spawnConfiguredNpcs(configuration);
        this.enabled = true;
        formGeneration.activateNext();
        registrations.scheduleImmediate(nextResourceId("shop-initial-recover"),
            () -> Bukkit.getOnlinePlayers().forEach(this::recoverPlayer));
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void openMainMenu(Player player) {
        if (!enabled || guiController == null) {
            player.sendMessage("§cEl shop no esta disponible.");
            return;
        }
        if (!ShopService.canOpen(plugin, player)) {
            return;
        }
        if (platformGateway.resolvePlatform(player.getUniqueId()) == ClientPlatform.BEDROCK) {
            if (bedrockFormSender != null) {
                openBedrockCategories(player);
            } else {
                guiController.openCategories(player);
            }
        } else if (nativeShop == null || !nativeShop.open(player, null)) {
            guiController.openCategories(player);
        }
    }

    public void configureNativeMenus(NativeMenus menus) {
        closeNativeShop();
        nativeMenus = menus;
        if (enabled && menus != null) {
            nativeShop = new NativeShop(plugin, menus, catalog, service, economyGateway, this::openClassicCategory);
        }
    }

    private void closeNativeShop() {
        if (nativeShop != null) {
            nativeShop.close();
            nativeShop = null;
        }
    }

    private void openClassicCategory(Player player, ShopCategory category) {
        if (enabled && guiController != null && player.isOnline()) {
            guiController.openCategory(player, category);
        }
    }

    public void configurePlatform(ClientPlatformGateway platformGateway, BedrockFormSender bedrockFormSender) {
        this.platformGateway = platformGateway == null ? ignored -> ClientPlatform.JAVA : platformGateway;
        this.bedrockFormSender = bedrockFormSender;
    }

    private void recoverPlayer(Player player) {
        ShopService active = service;
        if (enabled && active != null) {
            active.recover(player);
        }
    }

    private void openNpcShop(Player player, String shopId) {
        if (!enabled || !ShopService.canOpen(plugin, player)) {
            return;
        }
        ShopCategory category = catalog.category(shopId).orElse(null);
        if (category == null) {
            openMainMenu(player);
            return;
        }
        if (platformGateway.resolvePlatform(player.getUniqueId()) == ClientPlatform.BEDROCK) {
            if (bedrockFormSender != null) {
                openBedrockCategory(player, category);
            } else {
                guiController.openCategory(player, category);
            }
        } else if (nativeShop == null || !nativeShop.open(player, category)) {
            guiController.openCategory(player, category);
        }
    }

    private void openBedrockCategories(Player player) {
        UUID playerId = player.getUniqueId();
        long generation = formGeneration.current();
        ShopView view = new ShopView(
            "categories",
            "§6§lTienda BigCasares",
            "§7Elegí una categoría",
            economyGateway.format(economyGateway.balance(player)),
            catalog.categories().stream()
                .map(category -> new ShopViewItem(category.id(), category.name(), "", "", null, true))
                .toList()
        );
        BukkitRuntimeRegistrations activeRegistrations = registrations;
        boolean sent = bedrockFormSender.send(playerId, view,
            index -> activeRegistrations.guard(
                () -> handleBedrockCategoryResponse(playerId, generation, view, index)).run());
        if (!sent) {
            new ChatFallbackShopUi(plugin.getServer()).openShop(player.getUniqueId(), view);
        }
    }

    private void openBedrockCategory(Player player, ShopCategory category) {
        UUID playerId = player.getUniqueId();
        long generation = formGeneration.current();
        ShopView view = new ShopView(
            category.id(),
            category.name(),
            "§7Tocá un objeto para comprarlo",
            economyGateway.format(economyGateway.balance(player)),
            category.entries().stream().map(entry -> new ShopViewItem(
                entry.id(),
                entry.displayName() == null ? entry.id() : entry.displayName(),
                String.join("\n", entry.lore()),
                economyGateway.format(entry.buyPrice()),
                null,
                economyGateway.has(player, entry.buyPrice())
            )).toList()
        );
        BukkitRuntimeRegistrations activeRegistrations = registrations;
        boolean sent = bedrockFormSender.send(playerId, view,
            index -> activeRegistrations.guard(
                () -> handleBedrockPurchaseResponse(playerId, generation, view, index)).run());
        if (!sent) {
            new ChatFallbackShopUi(plugin.getServer()).openShop(player.getUniqueId(), view);
        }
    }

    private void handleBedrockCategoryResponse(UUID playerId, long generation, ShopView view, int index) {
        Player player = resolveActiveFormPlayer(playerId, generation);
        if (player == null || index < 0 || index >= view.items().size()) {
            return;
        }
        String categoryId = view.items().get(index).id();
        catalog.category(categoryId).ifPresent(category -> openBedrockCategory(player, category));
    }

    private void handleBedrockPurchaseResponse(UUID playerId, long generation, ShopView view, int index) {
        Player player = resolveActiveFormPlayer(playerId, generation);
        if (player == null || index < 0 || index >= view.items().size()) {
            return;
        }
        ShopPurchaseRequest request = new BedrockShopFormMapper().purchaseForButton(playerId, view, index);
        catalog.entry(request.shopId(), request.entryId()).ifPresent(entry -> {
            ShopService activeService = service;
            if (activeService == null) {
                return;
            }
            activeService.buyAsync(player, entry, result -> {
                if (player.isOnline()) {
                    player.sendMessage((result.success() ? "§a" : "§c") + result.message());
                }
            });
        });
    }

    private Player resolveActiveFormPlayer(UUID playerId, long generation) {
        Player player = plugin.getServer().getPlayer(playerId);
        boolean online = player != null && player.isOnline();
        return enabled && formGeneration.accepts(generation, online) ? player : null;
    }

    private void spawnConfiguredNpcs(YamlConfiguration configuration) {
        // Purge existing NPCs in worlds to avoid duplicates
        for (org.bukkit.World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (npcFactory.isShopNpc(entity)) {
                    entity.remove();
                }
            }
        }

        ConfigurationSection shops = configuration.getConfigurationSection("shops");
        if (shops == null) {
            return;
        }
        for (String shopId : shops.getKeys(false)) {
            ConfigurationSection npc = shops.getConfigurationSection(shopId + ".npc");
            if (npc == null || !npc.getBoolean("enabled", false)) {
                continue;
            }
            ConfigurationSection location = npc.getConfigurationSection("location");
            if (location == null) {
                plugin.getLogger().warning("Shop NPC " + shopId + " has no location.");
                continue;
            }
            org.bukkit.World world = Bukkit.getWorld(location.getString("world", "world"));
            if (world == null) {
                plugin.getLogger().warning("Shop NPC world is not loaded for " + shopId);
                continue;
            }
            ShopNpcDefinition definition = loadNpcDefinition(shopId, npc);
            Location spawn = new Location(
                world,
                location.getDouble("x"), location.getDouble("y"), location.getDouble("z"),
                (float) location.getDouble("yaw"), (float) location.getDouble("pitch")
            );
            try {
                List<Entity> spawnedEntities = npcFactory.spawn(spawn, definition);
                for (Entity e : spawnedEntities) {
                    npcs.add(e);
                    registrations.ownCleanup(nextResourceId("shop-npc"), () -> removeNpc(e));
                }
            } catch (IllegalArgumentException | IllegalStateException ex) {
                plugin.getLogger().warning("No se pudo crear el NPC de shop " + shopId + ": " + ex.getMessage());
            }
        }
    }

    private ShopNpcDefinition loadNpcDefinition(String shopId, ConfigurationSection npc) {
        ShopNpcType type = ShopNpcType.valueOf(npc.getString("type", "VILLAGER").toUpperCase(Locale.ROOT));
        ConfigurationSection skin = npc.getConfigurationSection("skin");
        ShopSkinSource skinSource = type == ShopNpcType.PLAYER_MODEL
            ? ShopSkinSource.valueOf(skin == null ? "PLAYER_NAME" : skin.getString("source", "PLAYER_NAME").toUpperCase(Locale.ROOT))
            : null;
        String skinValue = skin == null ? null : skin.getString("value", skin.getString("player-name"));
        Map<String, String> equipment = new LinkedHashMap<>();
        ConfigurationSection equipmentSection = npc.getConfigurationSection("equipment");
        if (equipmentSection != null) {
            equipmentSection.getKeys(false).forEach(key -> equipment.put(key, equipmentSection.getString(key, "AIR")));
        }
        return new ShopNpcDefinition(
            shopId,
            type,
            npc.getString("display-name", "§6§lMercader"),
            skinSource,
            skinValue,
            Pose.valueOf(npc.getString("pose", "STANDING").toUpperCase(Locale.ROOT)),
            npc.getBoolean("look-at-player", true),
            npc.getBoolean("immovable", true),
            equipment,
            npc.getString("profession", "none"),
            npc.getString("biome-type", "plains"),
            npc.getInt("level", 1),
            npc.getBoolean("baby", false)
        );
    }

    private void despawnNpcs() {
        npcs.forEach(this::removeNpc);
        npcs.clear();
    }

    private void removeNpc(Entity entity) {
        if (entity != null) {
            ClientEntityPresentationRegistry.unregister(entity.getUniqueId());
        }
        if (entity != null && entity.isValid()) {
            entity.remove();
        }
    }

    private String nextResourceId(String prefix) {
        return prefix + "-" + ++runtimeResourceSequence;
    }

    private void clearRuntimeState() {
        enabled = false;
        closeNativeShop();
        formGeneration.invalidate();
        npcs.clear();
        guiController = null;
        npcListener = null;
        npcFactory = null;
        service = null;
        economyGateway = null;
        persistence = null;
        activeScope = null;
        registrations = null;
    }
}

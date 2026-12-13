package dev.linqfy.bigCasares;

import dev.linqfy.bigCasares.blocks.CustomBlockRegistry;
import dev.linqfy.bigCasares.content.ContentItemFactory;
import dev.linqfy.bigCasares.content.ContentItemRegistry;
import dev.linqfy.bigCasares.items.CustomItemRegistry;
import dev.linqfy.bigCasares.communication.EmojiAliasService;
import dev.linqfy.bigCasares.command.BigCasaresCommand;
import dev.linqfy.bigCasares.command.CommandWrappers;
import dev.linqfy.bigCasares.command.RequiredCommandBindings;
import dev.linqfy.bigCasares.command.WrapperCommand;
import dev.linqfy.bigCasares.module.ModuleManager;
import dev.linqfy.bigCasares.module.ModuleLifecycleReport;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.RuntimeCleanupOutcome;
import dev.linqfy.bigCasares.module.runtime.RuntimeCleanupReport;
import dev.linqfy.bigCasares.module.runtime.RuntimeGeneration;
import dev.linqfy.bigCasares.modules.auctionhouse.AuctionHouseModule;
import dev.linqfy.bigCasares.modules.bounties.BountyModule;
import dev.linqfy.bigCasares.modules.casino.CasinoModule;
import dev.linqfy.bigCasares.modules.copperapple.CopperAppleModule;
import dev.linqfy.bigCasares.modules.customcrossbow.CustomCrossbowModule;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryModule;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitModule;
import dev.linqfy.bigCasares.modules.items.ItemCatalogModule;
import dev.linqfy.bigCasares.modules.geyser.BedrockShopForm;
import dev.linqfy.bigCasares.modules.geyser.GeyserIntegrationModule;
import dev.linqfy.bigCasares.modules.content.CustomContentModule;
import dev.linqfy.bigCasares.modules.danger.DangerModule;
import dev.linqfy.bigCasares.modules.dupes.DupeRestoreModule;
import dev.linqfy.bigCasares.modules.domination.DominationModule;
import dev.linqfy.bigCasares.modules.quadrants.QuadrantModule;
import dev.linqfy.bigCasares.modules.dimension.DimensionModule;
import dev.linqfy.bigCasares.modules.sift.SiftModule;
import dev.linqfy.bigCasares.modules.tombstone.TombstoneModule;
import dev.linqfy.bigCasares.modules.keepinventorytotem.KeepInventoryTotemModule;
import dev.linqfy.bigCasares.modules.elytrafailure.ElytraFailureModule;
import dev.linqfy.bigCasares.modules.humillacion.HumillacionModule;
import dev.linqfy.bigCasares.modules.villagermood.VillagerMoodModule;
import dev.linqfy.bigCasares.modules.specialitems.SpecialItemsModule;
import dev.linqfy.bigCasares.modules.duels.DuelsModule;
import dev.linqfy.bigCasares.modules.phasearrows.PhaseArrowsModule;
import dev.linqfy.bigCasares.modules.piranhas.PiranhasModule;
import dev.linqfy.bigCasares.modules.brainrot67.Brainrot67Module;
import dev.linqfy.bigCasares.modules.trimabilities.TrimAbilitiesModule;
import dev.linqfy.bigCasares.modules.warp.WarpModule;
import dev.linqfy.bigCasares.modules.worldpacks.WorldPackModule;
import dev.linqfy.bigCasares.modules.missions.MissionModule;
import dev.linqfy.bigCasares.modules.airdrop.AirdropModule;
import dev.linqfy.bigCasares.modules.auth.AuthModule;
import dev.linqfy.bigCasares.modules.acidrain.AcidRainModule;
import dev.linqfy.bigCasares.modules.alexscaves.AlexsCavesModule;
import dev.linqfy.bigCasares.modules.bloodmoon.BloodMoonModule;
import dev.linqfy.bigCasares.modules.jeremy.JeremyModule;
import dev.linqfy.bigCasares.modules.toffy.ToffyModule;
import dev.linqfy.bigCasares.modules.toffy.ToffySettings;
import dev.linqfy.bigCasares.modules.donpollos.DonPollosModule;
import dev.linqfy.bigCasares.modules.caichet.CaiChetModule;
import dev.linqfy.bigCasares.modules.mutango.MutangoModule;
import dev.linqfy.bigCasares.modules.mythicdungeons.MythicDungeonsModule;
import dev.linqfy.bigCasares.modules.celular.CelularModule;
import dev.linqfy.bigCasares.modules.relleno.RellenoModule;
import dev.linqfy.bigCasares.modules.mobscaling.MobScalingModule;
import dev.linqfy.bigCasares.modules.grapplinghook.GrapplingHookModule;
import dev.linqfy.bigCasares.modules.glider.GliderModule;
import dev.linqfy.bigCasares.modules.model.JavaModelGateway;
import dev.linqfy.bigCasares.modules.model.JavaModelGatewayFactory;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestModule;
import dev.linqfy.bigCasares.modules.nexus.NexusModule;
import dev.linqfy.bigCasares.modules.pveboss.PveBossModule;
import dev.linqfy.bigCasares.modules.resourcepack.ResourcePackModule;
import dev.linqfy.bigCasares.modules.schizophrenia.SchizophreniaModule;
import dev.linqfy.bigCasares.modules.shop.ShopModule;
import dev.linqfy.bigCasares.modules.tideframe.TideframeUiModule;
import dev.linqfy.bigCasares.modules.skillrating.SkillRatingModule;
import dev.linqfy.bigCasares.modules.smokebomb.SmokeBombModule;
import dev.linqfy.bigCasares.modules.teams.TeamModule;
import dev.linqfy.bigCasares.modules.discord.DiscordIntegrationModule;
import dev.linqfy.bigCasares.modules.endevent.EndEventModule;
import dev.linqfy.bigCasares.modules.forex.ForexModule;
import dev.linqfy.bigCasares.modules.forex.TeamServiceForexTeams;
import dev.linqfy.bigCasares.modules.moderation.ModerationModule;
import dev.linqfy.bigCasares.modules.servercontrol.ServerControlModule;
import dev.linqfy.bigCasares.modules.servercontrol.VanishSessionRegistry;
import dev.linqfy.bigCasares.platform.ClientPlatform;
import dev.linqfy.bigCasares.reload.ReloadCoordinator;
import dev.linqfy.bigCasares.reload.ReloadOperation;
import dev.linqfy.bigCasares.reload.ReloadResult;
import dev.linqfy.bigCasares.reload.ReloadStatus;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class BigCasares extends JavaPlugin {

    private static final List<String> ROOT_COMMAND_NAMES = List.of(
        "bigcasares", "shop", "rating", "team", "teammanage", "nexus", "boss", "tumba", "resourcepack"
    );
    // Wrapped roots keep working, but no longer suggest themselves: /jefes does.
    private static final TabCompleter HIDDEN_COMPLETION = (sender, command, alias, args) -> List.of();

    private ModuleManager moduleManager;
    private CustomItemRegistry customItemRegistry;
    private MissionModule missionModule;
    private BountyModule bountyModule;
    private ShopModule shopModule;
    private InventoryLimitModule inventoryLimitModule;
    private SkillRatingModule skillRatingModule;
    private DangerModule dangerModule;
    private TombstoneModule tombstoneModule;
    private KeepInventoryTotemModule keepInventoryTotemModule;
    private SpecialItemsModule specialItemsModule;
    private QuadrantModule quadrantModule;
    private WarpModule warpModule;

    private ResourcePackModule resourcePackModule;
    private ItemCatalogModule itemCatalogModule;
    private TeamModule teamModule;
    private NexusModule nexusModule;
    private PveBossModule pveBossModule;
    private NetheriteQuestModule netheriteQuestModule;
    private GeyserIntegrationModule geyserIntegrationModule;
    private AirdropModule airdropModule;
    private AcidRainModule acidRainModule;
    private BloodMoonModule bloodMoonModule;
    private JeremyModule jeremyModule;
    private ToffyModule toffyModule;
    // Survives clearRuntimeReferences() so a reload with broken Toffy files keeps the last working settings.
    private ToffySettings lastToffySettings;
    private DonPollosModule donPollosModule;
    private MutangoModule mutangoModule;
    private MythicDungeonsModule mythicDungeonsModule;
    private CaiChetModule caiChetModule;
    private CelularModule celularModule;
    private RellenoModule rellenoModule;
    private CasinoModule casinoModule;
    private ForexModule forexModule;
    private AuctionHouseModule auctionHouseModule;
    private GrapplingHookModule grapplingHookModule;
    private GliderModule gliderModule;
    private MobScalingModule mobScalingModule;
    private ModerationModule moderationModule;
    private ServerControlModule serverControlModule;
    private DiscordIntegrationModule discordIntegrationModule;
    private AuthModule authModule;
    private EndEventModule endEventModule;
    private ContentItemFactory contentItems;
    private CustomBlockRegistry customBlocks;
    private DimensionModule dimensionModule;
    private WorldPackModule worldPackModule;
    private CustomContentModule customContentModule;
    private SiftModule siftModule;
    private AlexsCavesModule alexsCavesModule;
    private EmojiAliasService emojiAliasService;
    private final VanishSessionRegistry vanishSessionRegistry = new VanishSessionRegistry();
    private final ReloadCoordinator reloadCoordinator = new ReloadCoordinator();
    private dev.linqfy.bigCasares.command.TimerCommand timerCommand;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            ModuleLifecycleReport activation = initializeRuntime(new RuntimeGeneration(0));
            if (activation.hasFailures()) {
                throw new IllegalStateException(
                    "BigCasares runtime activation failed",
                    activation.failures().getFirst().failure()
                );
            }
            registerCommands();
        } catch (RuntimeException | Error failure) {
            cleanupFailedStartup(failure);
            throw failure;
        }

        getLogger().info("BigCasares enabled. Active modules: "
            + moduleManager.getActiveModuleCount() + "/"
            + moduleManager.getRegisteredModuleCount());

    }

    @Override
    public void onDisable() {
        shutdownTimer();
        disableCurrentRuntime();
        logCleanupFailures(cleanupBukkitRuntime());
    }

    public CustomItemRegistry getCustomItemRegistry() {
        return customItemRegistry;
    }

    public MissionModule getMissionModule() {
        return missionModule;
    }

    public BountyModule getBountyModule() {
        return bountyModule;
    }

    public ShopModule getShopModule() {
        return shopModule;
    }

    public InventoryLimitModule getInventoryLimitModule() {
        return inventoryLimitModule;
    }

    public SkillRatingModule getSkillRatingModule() {
        return skillRatingModule;
    }

    public DangerModule getDangerModule() {
        return dangerModule;
    }

    public TombstoneModule getTombstoneModule() {
        return tombstoneModule;
    }
    
    public SpecialItemsModule getSpecialItemsModule() {
        return specialItemsModule;
    }

    public QuadrantModule getQuadrantModule() {
        return quadrantModule;
    }

    public WarpModule getWarpModule() {
        return warpModule;
    }

    public ResourcePackModule getResourcePackModule() {
        return resourcePackModule;
    }

    public ItemCatalogModule getItemCatalogModule() {
        return itemCatalogModule;
    }

    public TeamModule getTeamModule() {
        return teamModule;
    }

    public NexusModule getNexusModule() {
        return nexusModule;
    }

    public PveBossModule getPveBossModule() {
        return pveBossModule;
    }

    public NetheriteQuestModule getNetheriteQuestModule() {
        return netheriteQuestModule;
    }

    /** A boss died: its top three damage dealers get its soul (no-op while the netherite quests are off). */
    public void awardBossSouls(String bossId, String bossName, java.util.Map<UUID, Double> damageByPlayer) {
        NetheriteQuestModule quests = netheriteQuestModule;
        if (quests != null) {
            quests.awardBossSouls(bossId, bossName, damageByPlayer);
        }
    }

    public GeyserIntegrationModule getGeyserIntegrationModule() {
        return geyserIntegrationModule;
    }

    public AirdropModule getAirdropModule() {
        return airdropModule;
    }

    public AcidRainModule getAcidRainModule() {
        return acidRainModule;
    }

    public AlexsCavesModule getAlexsCavesModule() {
        return alexsCavesModule;
    }

    public BloodMoonModule getBloodMoonModule() {
        return bloodMoonModule;
    }

    public JeremyModule getJeremyModule() {
        return jeremyModule;
    }

    public ToffyModule getToffyModule() {
        return toffyModule;
    }

    public DonPollosModule getDonPollosModule() {
        return donPollosModule;
    }

    public MutangoModule getMutangoModule() {
        return mutangoModule;
    }

    public MythicDungeonsModule getMythicDungeonsModule() {
        return mythicDungeonsModule;
    }

    public CaiChetModule getCaiChetModule() {
        return caiChetModule;
    }

    public CelularModule getCelularModule() {
        return celularModule;
    }

    public RellenoModule getRellenoModule() {
        return rellenoModule;
    }

    public CasinoModule getCasinoModule() {
        return casinoModule;
    }

    public ForexModule getForexModule() {
        return forexModule;
    }

    public MobScalingModule getMobScalingModule() {
        return mobScalingModule;
    }

    public ModerationModule getModerationModule() {
        return moderationModule;
    }

    public ServerControlModule getServerControlModule() {
        return serverControlModule;
    }

    public AuctionHouseModule getAuctionHouseModule() {
        return auctionHouseModule;
    }

    public DiscordIntegrationModule getDiscordIntegrationModule() {
        return discordIntegrationModule;
    }

    public AuthModule getAuthModule() {
        return authModule;
    }

    public EndEventModule getEndEventModule() {
        return endEventModule;
    }

    public DimensionModule getDimensionModule() {
        return dimensionModule;
    }

    public SiftModule getSiftModule() {
        return siftModule;
    }

    public ContentItemFactory getContentItems() {
        return contentItems;
    }

    public CustomBlockRegistry getCustomBlocks() {
        return customBlocks;
    }

    public EmojiAliasService getEmojiAliasService() {
        return emojiAliasService;
    }

    public VanishSessionRegistry getVanishSessionRegistry() {
        return vanishSessionRegistry;
    }

    public boolean isReloadingPluginState() {
        return reloadCoordinator.isReloading();
    }

    public static List<String> frameworkV2ModuleOrder() {
        return List.of(
            "resource-pack-system",
            "team-system",
            "nexus-system",
            "entity-shop-system",
            "pve-boss-system",
            "geyser-integration"
        );
    }

    public ReloadResult reloadPluginState() {
        ReloadResult result = reloadCoordinator.execute(new ReloadOperation() {
            @Override
            public ModuleLifecycleReport disableRuntime() {
                return disableCurrentRuntime();
            }

            @Override
            public RuntimeCleanupReport cleanupRuntime() {
                RuntimeCleanupReport report = cleanupBukkitRuntime();
                logCleanupFailures(report);
                return report;
            }

            @Override
            public void reloadConfiguration() {
                reloadConfig();
            }

            @Override
            public ModuleLifecycleReport initializeRuntime(RuntimeGeneration generation) {
                return BigCasares.this.initializeRuntime(generation);
            }

            @Override
            public void bindCommands() {
                registerCommands();
            }

            @Override
            public int activeModuleCount() {
                return moduleManager == null ? 0 : moduleManager.getActiveModuleCount();
            }

            @Override
            public int registeredModuleCount() {
                return moduleManager == null ? 0 : moduleManager.getRegisteredModuleCount();
            }
        });
        if (result.status() == ReloadStatus.FAILED) {
            logReloadFailure(result);
        }
        return result;
    }

    public void openShop(Player player) {
        if (shopModule == null || !shopModule.isEnabled()) {
            player.sendMessage("§cEl shop no esta disponible.");
            return;
        }
        shopModule.openMainMenu(player);
    }

    public int enforceInventoryLimits(Player player) {
        return inventoryLimitModule == null ? 0 : inventoryLimitModule.enforce(player);
    }

    private ModuleLifecycleReport initializeRuntime(RuntimeGeneration generation) {
        this.customItemRegistry = new CustomItemRegistry();
        this.emojiAliasService = loadEmojiAliases();
        this.moduleManager = new ModuleManager(this, getConfig());
        this.missionModule = new MissionModule(this);
        this.bountyModule = new BountyModule(this);
        this.shopModule = new ShopModule(this);
        this.inventoryLimitModule = new InventoryLimitModule(this);
        this.skillRatingModule = new SkillRatingModule(this);
        
        this.dangerModule = new DangerModule(this);
        this.tombstoneModule = new TombstoneModule(this);
        this.specialItemsModule = new SpecialItemsModule(this);
        this.quadrantModule = new QuadrantModule(this);
        this.warpModule = new WarpModule(this);
        this.geyserIntegrationModule = new GeyserIntegrationModule(this);
        this.airdropModule = new AirdropModule(this);
        JavaModelGateway javaModels = JavaModelGatewayFactory.create(this);
        this.acidRainModule = new AcidRainModule(this, javaModels);
        this.bloodMoonModule = new BloodMoonModule(this, this::acidRainEventActive);
        this.jeremyModule = new JeremyModule(this, javaModels);
        this.donPollosModule = new DonPollosModule(this);
        this.mutangoModule = new MutangoModule(this);
        this.caiChetModule = new CaiChetModule(this);
        this.celularModule = new CelularModule(this);
        this.rellenoModule = new RellenoModule(this);
        this.casinoModule = new CasinoModule(this);
        this.auctionHouseModule = new AuctionHouseModule(this);
        this.grapplingHookModule = new GrapplingHookModule(this, javaModels);
        this.gliderModule = new GliderModule(this);
        this.mobScalingModule = new MobScalingModule(this);
        this.resourcePackModule = new ResourcePackModule(this, this::resolveClientPlatform);
        this.itemCatalogModule = new ItemCatalogModule(this, customItemRegistry);
        this.teamModule = new TeamModule(this);
        this.nexusModule = new NexusModule(this, playerId ->
            teamModule.service().flatMap(service -> service.findByMember(playerId)).map(team -> team.id()),
            teamId -> teamModule.service().flatMap(service -> service.findById(teamId))
                .map(team -> team.color().legacyCode() + team.name().toUpperCase() + " [" + team.tag() + "]"),
            javaModels);
        this.netheriteQuestModule = new NetheriteQuestModule(this);
        this.pveBossModule = new PveBossModule(
            this,
            this::resolveClientPlatform,
            playerId -> resourcePackModule != null
                && resourcePackModule.service().map(service -> service.hasLoadedPack(playerId)).orElse(false),
            javaModels
        );
        this.mythicDungeonsModule = new MythicDungeonsModule(
            this, javaModels, pveBossModule, customItemRegistry, this::resolveClientPlatform);
        this.forexModule = new ForexModule(this, new TeamServiceForexTeams(() -> teamModule == null
            ? Optional.empty() : teamModule.service()));
        ForexModule forex = forexModule;
        this.casinoModule.setCreditRating(forex::creditMultiplier);
        this.nexusModule.setContainerPass((playerId, teamId) -> forex.hasClanPass(playerId, teamId.toString()));
        this.moderationModule = new ModerationModule(this);
        this.serverControlModule = new ServerControlModule(
            this, moderationModule.audit(), moderationModule::acceptSignal, emojiAliasService
        );
        this.endEventModule = new EndEventModule(this);
        this.keepInventoryTotemModule = new KeepInventoryTotemModule(this);
        this.alexsCavesModule = new AlexsCavesModule(this, javaModels);
        DuelsModule duelsModule = new DuelsModule(this);
        this.tombstoneModule.setDeathCaptureEligibility(playerId ->
            (endEventModule == null || !endEventModule.bypassTombstone(playerId))
                && (keepInventoryTotemModule == null || !keepInventoryTotemModule.protectsDeath(playerId))
                && !duelsModule.protectsDeath(playerId)
                && (toffyModule == null || !toffyModule.protectsDeath(playerId)));
        this.discordIntegrationModule = new DiscordIntegrationModule(
            this, moderationModule.audit(), serverControlModule, emojiAliasService
        );
        this.authModule = new AuthModule(this, this::resolveClientPlatform, () -> discordIntegrationModule,
            vanishSessionRegistry);
        this.contentItems = new ContentItemFactory(new ContentItemRegistry());
        this.customBlocks = new CustomBlockRegistry();
        this.dimensionModule = new DimensionModule(this, this::matchesItemId);
        this.worldPackModule = new WorldPackModule(this);
        this.customContentModule = new CustomContentModule(this, customBlocks, contentItems);
        DimensionModule dimensions = dimensionModule;
        this.siftModule = new SiftModule(this, dimensions::platform, customBlocks, contentItems, javaModels,
            this::resolveClientPlatform);
        // After the dimension framework and the end event: the event services need both.
        this.toffyModule = new ToffyModule(this, lastToffySettings, dimensions::platform, this::serverControlPvp,
            endEventModule::bypassTombstone);
        this.shopModule.configurePlatform(this::resolveClientPlatform, this::sendBedrockShopForm);
        TideframeUiModule tideframeUiModule = new TideframeUiModule(
            playerId -> resourcePackModule != null
                && resourcePackModule.service().map(service -> service.hasLoadedBigCasaresPack(playerId)).orElse(false),
            playerId -> resolveClientPlatform(playerId) == ClientPlatform.BEDROCK
        );
        var nativeMenus = tideframeUiModule.attach(this);
        this.missionModule.configureNativeMenus(nativeMenus);
        this.shopModule.configureNativeMenus(nativeMenus);
        this.auctionHouseModule.configureNativeMenus(nativeMenus);
        this.acidRainModule.configureScreenOverlays(tideframeUiModule.overlays());
        this.missionModule.configureMenuTitleStyle(tideframeUiModule::style);
        this.shopModule.configureMenuTitleStyle(tideframeUiModule::style);

        moduleManager.register(new InventoryHistoryModule(this));
        moduleManager.register(resourcePackModule);
        moduleManager.register(new DupeRestoreModule(this));
        moduleManager.register(tideframeUiModule);
        moduleManager.register(itemCatalogModule);
        moduleManager.register(new CopperAppleModule(this));
        moduleManager.register(new SmokeBombModule(this));
        moduleManager.register(new CustomCrossbowModule(this));
        moduleManager.register(missionModule);
        moduleManager.register(bountyModule);
        moduleManager.register(inventoryLimitModule);
        moduleManager.register(skillRatingModule);
        moduleManager.register(dangerModule);
        moduleManager.register(quadrantModule);
        moduleManager.register(new DominationModule(this, quadrantModule::isFullPvp));
        moduleManager.register(tombstoneModule);
        moduleManager.register(duelsModule);
        moduleManager.register(keepInventoryTotemModule);
        moduleManager.register(new ElytraFailureModule(this));
        moduleManager.register(new TrimAbilitiesModule(this));
        moduleManager.register(new PhaseArrowsModule(this));
        moduleManager.register(new PiranhasModule(this));
        moduleManager.register(new Brainrot67Module(this));
        moduleManager.register(new HumillacionModule(this, tombstoneModule));
        moduleManager.register(specialItemsModule);
        moduleManager.register(warpModule);

        moduleManager.register(airdropModule);
        moduleManager.register(grapplingHookModule);
        moduleManager.register(gliderModule);
        moduleManager.register(mobScalingModule);
        moduleManager.register(new VillagerMoodModule(this));

        moduleManager.register(teamModule);
        moduleManager.register(nexusModule);
        moduleManager.register(acidRainModule);
        moduleManager.register(bloodMoonModule);
        moduleManager.register(jeremyModule);
        moduleManager.register(donPollosModule);
        moduleManager.register(mutangoModule);
        moduleManager.register(caiChetModule);
        moduleManager.register(celularModule);
        moduleManager.register(rellenoModule);
        moduleManager.register(new SchizophreniaModule(this));
        moduleManager.register(shopModule);
        moduleManager.register(casinoModule);
        moduleManager.register(forexModule);
        moduleManager.register(auctionHouseModule);
        moduleManager.register(netheriteQuestModule);
        moduleManager.register(alexsCavesModule);
        moduleManager.register(pveBossModule);
        moduleManager.register(mythicDungeonsModule);
        moduleManager.register(geyserIntegrationModule);
        moduleManager.register(moderationModule);
        moduleManager.register(serverControlModule);
        moduleManager.register(endEventModule);
        moduleManager.register(worldPackModule);
        moduleManager.register(dimensionModule);
        moduleManager.register(customContentModule);
        moduleManager.register(siftModule);
        moduleManager.register(toffyModule);
        moduleManager.register(discordIntegrationModule);
        // Registered last: it wires itself to the Discord gateway and is disabled first, releasing limbo players
        // while every other module is still active.
        moduleManager.register(authModule);
        return moduleManager.enableRegisteredModules(generation);
    }

    /** Matches an item against a vanilla id, a content id or a catalog id ({@code bigcasares:<id>}). */
    private boolean matchesItemId(org.bukkit.inventory.ItemStack stack, String id) {
        if (id.startsWith("minecraft:") && dev.linqfy.bigCasares.modules.netheritequest.BossSoulItem.isSoul(stack)) {
            return false; // a boss soul is not the vanilla echo shard it is built on
        }
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        if (id.startsWith("minecraft:")) {
            return stack.getType().getKey().asString().equals(id) && ContentItemFactory.idOf(stack).isEmpty();
        }
        var content = ContentItemFactory.idOf(stack);
        if (content.isPresent()) {
            return content.get().asString().equals(id);
        }
        String catalogId = id.startsWith("bigcasares:") ? id.substring("bigcasares:".length()) : id;
        return customItemRegistry != null
            && customItemRegistry.resolveItemId(stack).map(catalogId::equals).orElse(false);
    }

    /** PvP state chosen through server control, when that module is running. */
    private java.util.Optional<Boolean> serverControlPvp() {
        if (serverControlModule == null || serverControlModule.service() == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(serverControlModule.service().effectivePvp(java.time.Instant.now()));
    }

    private boolean acidRainEventActive() {
        try {
            return acidRainModule != null && acidRainModule.isEventRunning();
        } catch (IllegalStateException unavailable) {
            return false;
        }
    }

    public ClientPlatform resolvePlayerPlatform(UUID playerId) {
        return resolveClientPlatform(playerId);
    }

    private EmojiAliasService loadEmojiAliases() {
        var section = getConfig().getConfigurationSection("emoji-aliases");
        if (section == null) {
            return EmojiAliasService.defaults();
        }
        java.util.Map<String, String> aliases = new java.util.LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            aliases.put(key.startsWith(":") ? key : ":" + key + ":", section.getString(key, ""));
        }
        return new EmojiAliasService(aliases);
    }

    private ClientPlatform resolveClientPlatform(UUID playerId) {
        return geyserIntegrationModule == null
            ? ClientPlatform.JAVA
            : geyserIntegrationModule.platformGateway().resolvePlatform(playerId);
    }

    private boolean sendBedrockShopForm(
        UUID playerId,
        dev.linqfy.bigCasares.modules.shop.ShopView view,
        java.util.function.IntConsumer responseHandler
    ) {
        if (geyserIntegrationModule == null) {
            return false;
        }
        return geyserIntegrationModule.shopForms()
            .map(forms -> forms.show(playerId, new BedrockShopForm(
                view.title(),
                view.description() + "\n\n§fSaldo: §a" + view.balance(),
                view.items().stream().map(item -> new BedrockShopForm.Button(
                    item.name() + (item.price().isBlank() ? "" : "\n§7" + item.price()),
                    item.iconUrl()
                )).toList(),
                (ignored, index) -> responseHandler.accept(index)
            )))
            .orElse(false);
    }

    private void registerCommands() {
        BigCasaresCommand handler = new BigCasaresCommand(this);
        List<PluginCommand> commands = RequiredCommandBindings.resolve(this::getCommand, ROOT_COMMAND_NAMES);
        for (PluginCommand command : commands) {
            command.setExecutor(handler);
            command.setTabCompleter(handler);
        }
        
        shutdownTimer();
        dev.linqfy.bigCasares.command.TimerCommand timerCmd = new dev.linqfy.bigCasares.command.TimerCommand(this);
        timerCommand = timerCmd;
        PluginCommand timerPluginCmd = getCommand("timer");
        if (timerPluginCmd != null) {
            timerPluginCmd.setExecutor(timerCmd);
            timerPluginCmd.setTabCompleter(timerCmd);
            getServer().getPluginManager().registerEvents(timerCmd, this);
        }

        dev.linqfy.bigCasares.command.WarpCommand warpCmd = new dev.linqfy.bigCasares.command.WarpCommand(warpModule);
        PluginCommand warpPluginCmd = getCommand("warp");
        if (warpPluginCmd != null) {
            warpPluginCmd.setExecutor(warpCmd);
            warpPluginCmd.setTabCompleter(warpCmd);
        }

        bindCommandWrappers();
    }

    private void bindCommandWrappers() {
        for (CommandWrappers.Wrapper wrapper : CommandWrappers.ALL) {
            PluginCommand wrapperCommand = getCommand(wrapper.name());
            if (wrapperCommand == null) {
                getLogger().warning("Command wrapper is not declared in plugin.yml: " + wrapper.name());
                continue;
            }
            List<WrapperCommand.Leaf> leaves = new ArrayList<>();
            for (CommandWrappers.Entry entry : wrapper.entries()) {
                PluginCommand root = getCommand(entry.root());
                if (root == null) {
                    getLogger().warning("Command wrapper /" + wrapper.name() + " references an undeclared command: /" + entry.root());
                    continue;
                }
                leaves.add(new WrapperCommand.Leaf(
                    entry.leaf(), root, root.getExecutor(), root.getTabCompleter(), root.getPermission()));
                root.setTabCompleter(HIDDEN_COMPLETION);
            }
            WrapperCommand wrapperExecutor = new WrapperCommand(leaves);
            wrapperCommand.setExecutor(wrapperExecutor);
            wrapperCommand.setTabCompleter(wrapperExecutor);
        }
    }

    private void shutdownTimer() {
        if (timerCommand != null) {
            timerCommand.shutdown();
            timerCommand = null;
        }
    }

    private ModuleLifecycleReport disableCurrentRuntime() {
        ModuleManager retiringManager = moduleManager;
        try {
            return retiringManager == null
                ? ModuleLifecycleReport.empty()
                : retiringManager.disableActiveModules();
        } finally {
            clearRuntimeReferences();
        }
    }

    private RuntimeCleanupReport cleanupBukkitRuntime() {
        return BukkitRuntimeRegistrations.runTemporaryPluginWideFallback(this);
    }

    private void cleanupFailedStartup(Throwable failure) {
        try {
            ModuleLifecycleReport shutdown = disableCurrentRuntime();
            for (var outcome : shutdown.failures()) {
                failure.addSuppressed(outcome.failure());
            }
        } catch (Throwable shutdownFailure) {
            failure.addSuppressed(shutdownFailure);
        }
        RuntimeCleanupReport cleanup = cleanupBukkitRuntime();
        logCleanupFailures(cleanup);
        for (RuntimeCleanupOutcome outcome : cleanup.failures()) {
            failure.addSuppressed(outcome.failure());
        }
    }

    private void logCleanupFailures(RuntimeCleanupReport report) {
        for (RuntimeCleanupOutcome failure : report.failures()) {
            getLogger().log(
                java.util.logging.Level.SEVERE,
                "Failed temporary runtime cleanup: " + failure.resourceId(),
                failure.failure()
            );
        }
    }

    private void clearRuntimeReferences() {
        moduleManager = null;
        customItemRegistry = null;
        missionModule = null;
        bountyModule = null;
        shopModule = null;
        inventoryLimitModule = null;
        skillRatingModule = null;
        dangerModule = null;
        tombstoneModule = null;
        keepInventoryTotemModule = null;
        specialItemsModule = null;
        quadrantModule = null;
        warpModule = null;

        resourcePackModule = null;
        itemCatalogModule = null;
        teamModule = null;
        nexusModule = null;
        pveBossModule = null;
        mythicDungeonsModule = null;
        netheriteQuestModule = null;
        geyserIntegrationModule = null;
        airdropModule = null;
        acidRainModule = null;
        bloodMoonModule = null;
        jeremyModule = null;
        if (toffyModule != null && toffyModule.lastValidSettings() != null) {
            lastToffySettings = toffyModule.lastValidSettings();
        }
        toffyModule = null;
        donPollosModule = null;
        mutangoModule = null;
        celularModule = null;
        rellenoModule = null;
        casinoModule = null;
        forexModule = null;
        auctionHouseModule = null;
        grapplingHookModule = null;
        gliderModule = null;
        mobScalingModule = null;
        moderationModule = null;
        serverControlModule = null;
        endEventModule = null;
        dimensionModule = null;
        worldPackModule = null;
        customContentModule = null;
        siftModule = null;
        contentItems = null;
        customBlocks = null;
        alexsCavesModule = null;
        discordIntegrationModule = null;
        authModule = null;
        emojiAliasService = null;
    }

    private void logReloadFailure(ReloadResult result) {
        Throwable failure = result.failure();
        String message = "Plugin-state reload failed during " + result.failurePhase();
        if (failure == null) {
            getLogger().severe(message);
        } else {
            getLogger().log(java.util.logging.Level.SEVERE, message, failure);
        }
    }
}

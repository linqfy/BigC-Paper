package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.modules.model.JavaModelGateway;
import dev.linqfy.bigCasares.modules.model.JavaModelKeys;
import dev.linqfy.bigCasares.modules.environment.EnvironmentalVisualService;
import dev.linqfy.bigCasares.modules.resourcepack.BukkitResourcePackGateway;
import dev.linqfy.bigCasares.modules.resourcepack.JavaPackDelivery;
import dev.linqfy.bigCasares.modules.tideframe.ScreenOverlays;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

final class AcidRainRuntime {
    private static final String BYPASS_PERMISSION = "bigcasares.acidrain.bypass";

    private final BigCasares plugin;
    private final Clock clock;
    private final Random random = new Random();
    private final AcidRainExposureCache exposureCache = new AcidRainExposureCache();
    private final Map<String, WeatherSnapshot> weatherSnapshots = new LinkedHashMap<>();
    private final AcidRainWeather weather;
    private final AcidRainMobController mobs;
    private final AcidRainHazards hazards;
    /** The storm on the screen and in the action bar (no boss bar, no chat spam). */
    private final AcidRainHud hud = new AcidRainHud();
    /** The catalog's umbrella, gas mask, acid suit and antacid. */
    private final AcidRainGear gear;
    /** Players the umbrella keeps dry right now, and the tick it last lost durability. */
    private final Set<UUID> underUmbrella = new java.util.HashSet<>();
    private final Map<UUID, Long> umbrellaWornAt = new java.util.HashMap<>();
    private AcidRainLevel lastLevel;
    private AcidRainSettings settings;
    private AcidRainConfigLoadResult configLoad;
    private AcidRainStormService stormService;
    private AcidRainDamageService damageService;
    private AcidRainEnvironmentService environmentService;
    private AcidRainProtectionService protectionService;
    private AcidRainMobSpawnService mobSpawnService;
    private final EnvironmentalVisualService environmentalVisuals;
    private AcidRainState lastState = AcidRainState.INACTIVE;
    private long tickCounter;
    private long environmentTicks;
    private long lastWarningMessageEpochSecond = Long.MIN_VALUE;
    private boolean manuallyStoppedPresentation;

    AcidRainRuntime(
        BigCasares plugin,
        AcidRainSettings settings,
        AcidRainConfigLoadResult configLoad,
        Clock clock,
        JavaModelGateway models
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.weather = new AcidRainWeather(new BukkitResourcePackGateway(plugin.getServer()),
            clock::millis);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.configLoad = Objects.requireNonNull(configLoad, "configLoad");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.mobs = new AcidRainMobController(plugin, Objects.requireNonNull(models, "models"),
            () -> this.settings.mobs(), AcidRainRuntime::resolveSound);
        this.stormService = new AcidRainStormService(settings, clock);
        this.damageService = new AcidRainDamageService(settings);
        this.environmentService = new AcidRainEnvironmentService(settings.environment());
        this.protectionService = new AcidRainProtectionService(settings.protection());
        this.gear = new AcidRainGear(stack -> plugin.getCustomItemRegistry().resolveItemId(stack));
        this.protectionService.gear(gear);
        this.mobSpawnService = new AcidRainMobSpawnService(settings.mobs());
        this.environmentalVisuals = new EnvironmentalVisualService(settings.feedback().visuals());
        this.hazards = new AcidRainHazards(plugin, () -> this.settings, this::exposureSnapshot,
            AcidRainRuntime::resolveSound, playerId -> {
                this.stormService.decontaminate(playerId.toString());
                hud.washed(playerId);
            });
        this.mobs.onMelted(hazards::onMobMelted);
        this.mobs.onPuddle(hazards::puddleAt);
        this.hazards.acidProof(gear::acidProof);
        this.hazards.openSky(player -> exposureCache.isExposed(player, tickCounter, this.settings));
        this.hud.umbrella(underUmbrella::contains);
        stormService.deferAutomaticStart(clock.instant());
    }

    /** Lets the storm draw on the screens of Java players with the pack (tideframe-ui); null keeps it text only. */
    void overlays(ScreenOverlays overlays) {
        hud.overlays(overlays);
    }

    /** Water, milk or an antacid washed the player clean. */
    void washed(Player player) {
        stormService.decontaminate(player.getUniqueId().toString());
        hud.washed(player.getUniqueId());
    }

    AcidRainStartResult start(AcidRainLevel level) {
        AcidRainStartResult result = stormService.startNow(level == null ? settings.defaultLevel() : level, clock.instant());
        if (result.started()) {
            // Only a storm that really starts lifts a manual stop: a refused start (while the last one is still
            // passing) must not bring the weather layer or the overlays back.
            manuallyStoppedPresentation = false;
            onStateChanged(AcidRainState.INACTIVE, AcidRainState.ACTIVE, stormService.snapshot());
        }
        return result;
    }

    AcidRainTransitionResult stop(String reason) {
        AcidRainTransitionResult result = stormService.stop(clock.instant(), reason);
        mobSpawnService.stop();
        if (result.transitioned()) {
            tell("Un admin cortó la lluvia ácida.", NamedTextColor.GRAY);
            hud.clearAll(plugin.getServer().getOnlinePlayers());
            // Stopped by hand: the pack dissolves within two seconds.
            mobs.meltAll(40L);
            manuallyStoppedPresentation = true;
            damageService.clear();
            environmentService.resetEvent();
            exposureCache.clear();
            stormService.clearTemporaryState();
            restoreWeather();
        }
        return result;
    }

    void tickLifecycle() {
        Instant now = clock.instant();
        AcidRainState before = stormService.snapshot(now).state();
        if (before == AcidRainState.INACTIVE) {
            AcidRainStartResult automatic = stormService.attemptAutomaticStart(now, random.nextInt(100));
            if (automatic.started()) {
                manuallyStoppedPresentation = false;
            }
        }
        stormService.tick(now);
        AcidRainSnapshot snapshot = stormService.snapshot(now);
        if (before != snapshot.state()) {
            onStateChanged(before, snapshot.state(), snapshot);
        }
        if (snapshot.state() == AcidRainState.ACTIVE && before == AcidRainState.ACTIVE && lastLevel != null
            && snapshot.level() != lastLevel) {
            // Escalation: say it, and darken the sky from toxic up.
            tell("La lluvia se volvió " + levelName(snapshot.level()).toUpperCase(java.util.Locale.ROOT)
                + ": quema más rápido.", NamedTextColor.RED);
            playSound(affectedPlayers(), settings.feedback().startSound());
            applyWeather(snapshot);
        }
        lastLevel = snapshot.state() == AcidRainState.INACTIVE ? null : snapshot.level();
        lastState = snapshot.state();
    }

    void tickDamage() {
        AcidRainSnapshot storm = stormService.snapshot();
        if (storm.state() != AcidRainState.ACTIVE) {
            return;
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            AcidRainExposureSnapshot exposure = exposureSnapshot(player);
            AcidRainDamageDecision decision = damageService.evaluate(exposure, storm, clock.instant());
            if (!decision.applies()) {
                continue;
            }
            // A player soaked in acid (full meter) takes half again as much.
            double damage = decision.damage() * hud.meter().damageMultiplier(player.getUniqueId().toString());
            player.damage(damage);
            hud.burned(player, damage, storm, settings, exposure);
            applyLevelEffects(player, storm.level());
            stormService.contaminate(new AcidRainContamination(
                player.getUniqueId().toString(),
                decision.contaminationIntensity(),
                clock.instant().plusSeconds(30)
            ));
        }
    }

    void tickFeedback() {
        tickCounter += 10L;
        AcidRainSnapshot storm = stormService.snapshot();
        if (storm.state() == AcidRainState.INACTIVE || manuallyStoppedPresentation) {
            weather.stormOver();
            // The weather layer comes off here, a tick at a time, so it waits out the gap between reloads.
            if (weather.anyRequested()) {
                for (Player player : plugin.getServer().getOnlinePlayers()) updateWeather(player, storm);
            }
            return;
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) updateWeather(player, storm);
        if (settings.feedback().actionBar().enabled()) {
            hud.tick(plugin.getServer().getOnlinePlayers(), storm, settings, this::exposureSnapshot,
                player -> storm.worlds().isAffected(player.getWorld().getName()));
        }
        if ((storm.state() == AcidRainState.WARNING || storm.state() == AcidRainState.ACTIVE)
            && settings.feedback().particles().enabled()
            && settings.feedback().visuals().enabled()
            && tickCounter % settings.feedback().visuals().intervalTicks() == 0L) {
            spawnParticles(storm);
        }
    }

    void tickEnvironment() {
        AcidRainSnapshot storm = stormService.snapshot();
        if (storm.state() != AcidRainState.ACTIVE || !settings.environment().destruction().canDestroyBlocks()) {
            return;
        }
        AcidRainLevelDestructionSettings levelDestruction = settings.settingsFor(storm.level()).destruction();
        int intervalTicks = Math.max(1, levelDestruction.intervalTicks());
        environmentTicks += 10L;
        if (environmentTicks < intervalTicks) {
            return;
        }
        environmentTicks = environmentTicks % intervalTicks;
        harvestEnvironmentalCandidates(storm, Math.max(0, levelDestruction.candidatesPerCycle()));
        environmentService.processSecond(new BukkitAcidRainBlockAccess(plugin, storm), storm, clock.instant());
    }

    void tickMobs() {
        AcidRainSnapshot storm = stormService.snapshot();
        syncMobScheduler(storm);
        AcidRainMobCycleDecision decision = mobSpawnService.cycleDecision(storm, mobs.activeCount(), 10L);
        mobs.tick(10L, storm, decision.spawnAllowed() ? decision.attempts() : 0, mobSpawnService::pickType);
        hazards.tick(10L, storm);
    }

    void onMilk(Player player) {
        hazards.onMilk(player);
    }

    boolean tryFillFlask(Player player, ItemStack held, org.bukkit.inventory.EquipmentSlot hand) {
        // A catalog item that happens to be a glass bottle (the nitric acid) is not an empty bottle.
        if (gear.id(held) != null) return false;
        return hazards.tryFill(player, held, stormService.snapshot(), hand);
    }

    /** Something was eaten or drunk: the antacid washes the acid off and heals a little. */
    void onConsume(Player player, ItemStack item) {
        if (!gear.is(item, AcidRainGear.ANTACID)) return;
        hazards.antacid(player);
        var maxHealth = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        double max = maxHealth == null ? 20.0 : maxHealth.getValue();
        player.setHealth(Math.min(max, player.getHealth() + AcidRainGear.ANTACID_HEAL));
        player.sendActionBar(Component.text("El antiácido te sacó el ácido de encima (+2❤)", NamedTextColor.AQUA));
    }

    boolean onFlaskSplash(org.bukkit.entity.ThrownPotion potion, java.util.Collection<LivingEntity> affected,
                          java.util.function.BiConsumer<LivingEntity, Double> setIntensity) {
        return hazards.onFlaskSplash(potion, affected, setIntensity);
    }

    private void syncMobScheduler(AcidRainSnapshot storm) {
        boolean shouldRun = settings.mobs().enabled()
            && storm != null
            && storm.state() == AcidRainState.ACTIVE;
        if (shouldRun) {
            mobSpawnService.start();
        } else {
            mobSpawnService.stop();
        }
    }

    /**
     * A tagged Acid Rain mob died: release its model, replace the vanilla
     * loot with the family's {@code nitric_acid} drop.
     */
    void onMobDeath(LivingEntity entity, AcidRainMobTagStore store, List<ItemStack> drops) {
        AcidRainMobType type = AcidRainMobIdentity.typeOf(store).orElse(AcidRainMobType.CRAWLER);
        mobs.onDeath(entity, type, drops, amount -> {
            try {
                return plugin.getCustomItemRegistry().createItemStack("nitric_acid", amount);
            } catch (RuntimeException failure) {
                plugin.getLogger().warning("[AcidRain] Could not create nitric acid drop: " + failure.getMessage());
                return null;
            }
        });
    }

    void onMobAttack(LivingEntity entity, Entity victim) {
        mobs.onAttack(entity);
        if (victim instanceof Player player && mobs.typeOf(entity) == AcidRainMobType.BRUTE
            && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            hazards.corrodeByHit(player);
        }
    }

    void onMobHurt(LivingEntity entity) {
        mobs.onHurt(entity);
    }

    void onEntitiesLoaded(java.util.Collection<? extends Entity> entities) {
        mobs.onEntitiesLoaded(entities);
    }

    void removeOrphanMobs() {
        mobs.removeOrphans();
    }

    boolean replaceSpitterShot(LivingEntity shooter, org.bukkit.util.Vector arrowVelocity) {
        return mobs.replaceShot(shooter, arrowVelocity);
    }

    boolean onAcidSpitHit(org.bukkit.entity.Projectile projectile, Entity hit) {
        return mobs.onProjectileHit(projectile, hit);
    }

    /** Ticks the storm mobs get to dissolve during the recovery phase. */
    private long meltWindowTicks() {
        long ending = Math.max(0, settings.duration().endingSeconds()) * 20L;
        long margin = settings.mobs().tuning().meltTicks() + 20L;
        return Math.max(20L, ending - margin);
    }

    void invalidateExposure(UUID playerId) {
        exposureCache.invalidate(playerId);
    }

    void worldChanged(Player player) {
        invalidateExposure(player.getUniqueId());
        updateWeather(player, stormService.snapshot());
    }

    private void updateWeather(Player player, AcidRainSnapshot storm) {
        var packs = plugin.getResourcePackModule();
        // The layer goes in when the warning starts (the client reloads its resources for a moment, while the player
        // can still reach a roof) and stays until the storm is over, so the reload never lands in the rain.
        boolean active = storm.state() != AcidRainState.INACTIVE && !manuallyStoppedPresentation
            && storm.worlds().isAffected(player.getWorld().getName());
        var layer = active && packs != null ? packs.acidWeatherFor(player) : java.util.Optional.<JavaPackDelivery>empty();
        // The main pack sent again (a pack reload, a retry) is not "loaded" for a moment: a layer the player already
        // has stays, instead of coming off and going back on, two reloads for nothing.
        if (active && layer.isEmpty() && weather.holds(player.getUniqueId())) return;
        weather.update(player.getUniqueId(), layer);
    }

    /** The client answered about a resource pack: the weather layer retries a failed download, never a refusal. */
    void packAnswered(UUID playerId, UUID packId, String status) {
        AcidRainWeather.Answer answer = switch (status) {
            case "SUCCESSFULLY_LOADED" -> AcidRainWeather.Answer.LOADED;
            case "FAILED_DOWNLOAD", "INVALID_URL", "FAILED_RELOAD" -> AcidRainWeather.Answer.FAILED;
            case "DECLINED" -> AcidRainWeather.Answer.DECLINED;
            default -> AcidRainWeather.Answer.OTHER;
        };
        weather.answered(playerId, packId, answer);
    }

    void removePlayer(UUID playerId) {
        weather.forget(playerId);
        exposureCache.invalidate(playerId);
        underUmbrella.remove(playerId);
        umbrellaWornAt.remove(playerId);
        hazards.forget(playerId);
        hud.forget(playerId);
    }

    void updateSettings(AcidRainSettings settings, AcidRainConfigLoadResult load) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.configLoad = Objects.requireNonNull(load, "load");
        stormService.updateSettings(settings);
        damageService.updateSettings(settings);
        environmentService.updateSettings(settings.environment());
        protectionService.updateSettings(settings.protection());
        mobSpawnService.updateSettings(settings.mobs());
        environmentalVisuals.updateSettings(settings.feedback().visuals());
        exposureCache.clear();
    }

    void markConfigLoad(AcidRainConfigLoadResult load) {
        this.configLoad = load;
    }

    AcidRainSnapshot snapshot() {
        return stormService.snapshot();
    }

    List<String> infoLines(AcidRainConfigLoadResult load) {
        AcidRainSnapshot snapshot = stormService.snapshot();
        List<String> lines = new ArrayList<>();
        lines.add(ChatColor.GREEN + "Lluvia ácida");
        lines.add(ChatColor.GRAY + "Estado: " + ChatColor.YELLOW + stateName(snapshot.state()));
        lines.add(ChatColor.GRAY + "Nivel: " + ChatColor.YELLOW + levelName(snapshot.level()));
        lines.add(ChatColor.GRAY + "Falta: " + ChatColor.YELLOW + formatTime(snapshot.remainingSeconds()));
        lines.add(ChatColor.GRAY + "Mundos: " + ChatColor.YELLOW + String.join(", ", settings.worlds().enabled()));
        lines.add(ChatColor.GRAY + "Mobs: " + (settings.mobs().enabled()
            ? ChatColor.GREEN + "activados (en todos los niveles)"
            : ChatColor.RED + "desactivados"));
        lines.add(ChatColor.GRAY + "Config: " + (load.valid() ? ChatColor.GREEN + "válida" : ChatColor.RED + "inválida"));
        if (!load.valid()) {
            lines.add(ChatColor.RED + "Errores: " + load.errors().size());
        }
        return lines;
    }

    void shutdown() {
        hud.clearAll(plugin.getServer().getOnlinePlayers());
        stormService.shutdown();
        mobSpawnService.stop();
        mobs.shutdown();
        hazards.shutdown();
        damageService.clear();
        environmentService.resetEvent();
        exposureCache.clear();
        weather.clear();
        restoreWeather();
    }

    private AcidRainExposureSnapshot exposureSnapshot(Player player) {
        boolean bypass = player.hasPermission(BYPASS_PERMISSION)
            || player.getGameMode() == GameMode.CREATIVE
            || player.getGameMode() == GameMode.SPECTATOR;
        boolean exposed = exposureCache.isExposed(player, tickCounter, settings);
        if (exposed && !bypass && underUmbrella(player)) {
            exposed = false;
        } else if (!exposed) {
            underUmbrella.remove(player.getUniqueId());
        }
        double protection = protectionService.protectionFor(player);
        return new AcidRainExposureSnapshot(
            player.getUniqueId().toString(),
            player.getWorld().getName(),
            player.isOnline(),
            exposed,
            bypass,
            protection
        );
    }

    /**
     * Whether an umbrella in either hand keeps the player out of the rain. While it does in an active storm it loses
     * one point of durability every {@link AcidRainGear#UMBRELLA_WEAR_TICKS} ticks (it breaks like a tool).
     */
    private boolean underUmbrella(Player player) {
        UUID id = player.getUniqueId();
        org.bukkit.inventory.EquipmentSlot hand = gear.umbrellaHand(player);
        if (hand == null) {
            underUmbrella.remove(id);
            return false;
        }
        underUmbrella.add(id);
        AcidRainSnapshot storm = stormService.snapshot();
        if (storm.state() == AcidRainState.ACTIVE && storm.worlds().isAffected(player.getWorld().getName())) {
            long last = umbrellaWornAt.getOrDefault(id, Long.MIN_VALUE / 2);
            if (tickCounter - last >= AcidRainGear.UMBRELLA_WEAR_TICKS) {
                umbrellaWornAt.put(id, tickCounter);
                player.damageItemStack(hand, 1);
            }
        }
        return true;
    }

    private void onStateChanged(AcidRainState before, AcidRainState after, AcidRainSnapshot snapshot) {
        if (after == AcidRainState.WARNING) {
            environmentService.resetEvent();
            // Only where it will rain: the countdown itself is on the screen (and in the action bar).
            for (Player player : affectedPlayers()) {
                for (String line : settings.warning().messages()) player.sendMessage(color(line));
            }
            playSound(affectedPlayers(), settings.warning().sound());
            lastWarningMessageEpochSecond = clock.instant().getEpochSecond();
            return;
        }
        if (after == AcidRainState.ACTIVE) {
            manuallyStoppedPresentation = false;
            environmentService.resetEvent();
            environmentTicks = 0;
            applyWeather(snapshot);
            tell("Empezó la lluvia " + levelName(snapshot.level()) + ". Quema a quien esté a cielo abierto.",
                NamedTextColor.GREEN);
            playSound(affectedPlayers(), settings.feedback().startSound());
            return;
        }
        if (after == AcidRainState.ENDING) {
            // The weather layer stays until the storm is over (restoreWeather): taking it off here and putting it
            // back on the next tick would reload the client's resources twice in a row.
            mobSpawnService.stop();
            mobs.meltAll(meltWindowTicks());
            damageService.clear();
            environmentService.resetEvent();
            stormService.clearTemporaryState();
            tell("La lluvia ácida está pasando.", NamedTextColor.YELLOW);
            playSound(affectedPlayers(), settings.feedback().stopSound());
            return;
        }
        if (after == AcidRainState.INACTIVE) {
            mobSpawnService.stop();
            // Covers storms that skip recovery (ending-seconds 0): nothing outlives the storm.
            mobs.meltAll(20L);
            damageService.clear();
            environmentService.resetEvent();
            stormService.clearTemporaryState();
            restoreWeather();
            if (before == AcidRainState.ENDING) tell("Pasó la lluvia ácida.", NamedTextColor.GREEN);
            hud.clearAll(plugin.getServer().getOnlinePlayers());
            hud.meter().clearAll();
            manuallyStoppedPresentation = false;
        }
    }

    /** A short line to the players of the worlds the storm covers, never to the whole server. */
    private void tell(String text, NamedTextColor colour) {
        Component line = Component.text("[Lluvia ácida] ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
            .append(Component.text(text, colour).decoration(TextDecoration.BOLD, false));
        for (Player player : affectedPlayers()) player.sendMessage(line);
    }

    static String levelName(AcidRainLevel level) {
        return switch (level == null ? AcidRainLevel.ACID : level) {
            case ACID -> "ácida";
            case TOXIC -> "tóxica";
            case CHEMICAL -> "química";
        };
    }

    private static String stateName(AcidRainState state) {
        return switch (state) {
            case INACTIVE -> "sin tormenta";
            case WARNING -> "aviso";
            case ACTIVE -> "lloviendo";
            case ENDING -> "pasando";
        };
    }

    private void spawnParticles(AcidRainSnapshot storm) {
        dev.linqfy.bigCasares.modules.environment.EnvironmentalVisualProfile profile =
            AcidRainVisualProfiles.forLevel(storm.level());
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            AcidRainExposureSnapshot exposure = exposureSnapshot(player);
            if (!storm.worlds().isAffected(player.getWorld().getName())) {
                continue;
            }
            if (profile == dev.linqfy.bigCasares.modules.environment.EnvironmentalVisualProfile.ACID_RAIN
                && !exposure.exposed()) {
                continue;
            }
            environmentalVisuals.show(player, profile);
        }
    }

    private void harvestEnvironmentalCandidates(AcidRainSnapshot storm, int levelCandidates) {
        AcidRainDestructionSettings destruction = settings.environment().destruction();
        int radius = Math.max(0, destruction.radius());
        int candidates = Math.max(0, levelCandidates);
        int verticalScanDepth = Math.max(0, destruction.verticalScanDepth());
        if (radius == 0 || candidates == 0) {
            return;
        }
        Set<Material> whitelist = destruction.whitelist();
        AcidRainBlockSafetyPolicy safetyPolicy = AcidRainBlockSafetyPolicy.fromSettings(settings.environment());
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            World world = player.getWorld();
            if (!storm.worlds().isAffected(world.getName())) {
                continue;
            }
            Location origin = player.getLocation();
            int originX = origin.getBlockX();
            int originZ = origin.getBlockZ();
            int originY = origin.getBlockY();
            for (int index = 0; index < candidates; index++) {
                int x = originX + random.nextInt(radius * 2 + 1) - radius;
                int z = originZ + random.nextInt(radius * 2 + 1) - radius;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                findErosionCandidateY(world, x, z, originY, verticalScanDepth, whitelist, safetyPolicy)
                    .ifPresent(y -> environmentService.enqueue(
                        new AcidRainErosionCandidate(world.getName(), originX, originZ, radius, x, y, z)));
            }
        }
    }

    private java.util.OptionalInt findErosionCandidateY(
        World world,
        int x,
        int z,
        int playerY,
        int verticalScanDepth,
        Set<Material> whitelist,
        AcidRainBlockSafetyPolicy safetyPolicy
    ) {
        int highestY = world.getHighestBlockYAt(x, z);
        int surfaceMinY = Math.max(world.getMinHeight(), highestY - verticalScanDepth);
        for (int y = highestY; y >= surfaceMinY; y--) {
            Material material = world.getBlockAt(x, y, z).getType();
            if (safetyPolicy.canErode(material)) {
                return java.util.OptionalInt.of(y);
            }
        }

        int localMaxY = Math.min(world.getMaxHeight() - 1, playerY + verticalScanDepth);
        int localMinY = Math.max(world.getMinHeight(), playerY - verticalScanDepth);
        for (int y = localMaxY; y >= localMinY; y--) {
            Material material = world.getBlockAt(x, y, z).getType();
            if (!whitelist.contains(material)) {
                continue;
            }
            if (safetyPolicy.canErode(material)) {
                return java.util.OptionalInt.of(y);
            }
        }
        return java.util.OptionalInt.empty();
    }

    private void applyLevelEffects(Player player, AcidRainLevel level) {
        AcidRainLevelSettings levelSettings = settings.settingsFor(level);
        int durationTicks = Math.max(40, levelSettings.intervalSeconds() * 20);
        for (String raw : levelSettings.effects()) {
            org.bukkit.potion.PotionEffectType type = potionEffect(raw);
            if (type == null) {
                continue;
            }
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(type, durationTicks, 0, true, false, true));
        }
    }

    private void playSound(Collection<? extends Player> players, AcidRainSoundSettings settings) {
        if (!settings.enabled()) {
            return;
        }
        Sound sound = resolveSound(settings.sound());
        if (sound == null) {
            return;
        }
        for (Player player : players) {
            player.playSound(player.getLocation(), sound, settings.volume(), settings.pitch());
        }
    }

    private static org.bukkit.potion.PotionEffectType potionEffect(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "POISON" -> org.bukkit.potion.PotionEffectType.POISON;
            case "WEAKNESS" -> org.bukkit.potion.PotionEffectType.WEAKNESS;
            case "SLOWNESS", "SLOW" -> org.bukkit.potion.PotionEffectType.SLOWNESS;
            case "NAUSEA", "CONFUSION" -> org.bukkit.potion.PotionEffectType.NAUSEA;
            case "BLINDNESS" -> org.bukkit.potion.PotionEffectType.BLINDNESS;
            case "WITHER" -> org.bukkit.potion.PotionEffectType.WITHER;
            default -> null;
        };
    }

    private static Sound resolveSound(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String configured = raw.trim();
        NamespacedKey direct = NamespacedKey.fromString(configured.toLowerCase(java.util.Locale.ROOT));
        if (direct != null) {
            Sound sound = Registry.SOUNDS.get(direct);
            if (sound != null) {
                return sound;
            }
        }
        String legacy = configured.toUpperCase(java.util.Locale.ROOT);
        int namespace = legacy.indexOf(':');
        if (namespace >= 0) {
            legacy = legacy.substring(namespace + 1);
        }
        String finalLegacy = legacy;
        return Registry.SOUNDS.keyStream()
            .filter(key -> key.getKey().toUpperCase(java.util.Locale.ROOT).replace('.', '_').equals(finalLegacy))
            .findFirst()
            .map(Registry.SOUNDS::get)
            .orElse(null);
    }

    private Collection<? extends Player> affectedPlayers() {
        return plugin.getServer().getOnlinePlayers().stream()
            .filter(player -> settings.worlds().isAffected(player.getWorld().getName()))
            .toList();
    }

    private void applyWeather(AcidRainSnapshot snapshot) {
        for (World world : plugin.getServer().getWorlds()) {
            if (!snapshot.worlds().isAffected(world.getName())) {
                continue;
            }
            weatherSnapshots.putIfAbsent(world.getName(), new WeatherSnapshot(
                world.hasStorm(),
                world.isThundering(),
                world.getWeatherDuration(),
                world.getThunderDuration()
            ));
            world.setStorm(true);
            world.setWeatherDuration(Math.max(20, snapshot.remainingSeconds() * 20));
            // From toxic up the sky goes dark with thunder clouds.
            if (snapshot.level() != AcidRainLevel.ACID) {
                world.setThundering(true);
                world.setThunderDuration(Math.max(20, snapshot.remainingSeconds() * 20));
            }
        }
    }

    private void restoreWeather() {
        for (Map.Entry<String, WeatherSnapshot> entry : weatherSnapshots.entrySet()) {
            World world = plugin.getServer().getWorld(entry.getKey());
            if (world == null) {
                continue;
            }
            WeatherSnapshot snapshot = entry.getValue();
            world.setStorm(snapshot.storm());
            world.setThundering(snapshot.thundering());
            world.setWeatherDuration(snapshot.weatherDuration());
            world.setThunderDuration(snapshot.thunderDuration());
        }
        weatherSnapshots.clear();
    }

    private static String color(String raw) {
        return ChatColor.translateAlternateColorCodes('&', raw == null ? "" : raw);
    }

    private static String formatTime(int seconds) {
        int safe = Math.max(0, seconds);
        return "%02d:%02d".formatted(safe / 60, safe % 60);
    }

    private record WeatherSnapshot(boolean storm, boolean thundering, int weatherDuration, int thunderDuration) {
    }
}

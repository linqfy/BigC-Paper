package dev.linqfy.bigCasares.modules.missions;

import dev.linqfy.bigCasares.combat.HarmProbeEvent;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.modules.mythicdungeons.MythicBossDefeatedEvent;
import dev.linqfy.bigCasares.modules.mythicdungeons.MythicCulture;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.HorseJumpEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class MissionListener implements Listener {

    private static final int ANVIL_RESULT_SLOT = 2;

    private final MissionModule module;
    private final NamespacedKey customEntityKey;
    private final NamespacedKey mythicMobKey;
    private final BukkitRuntimeRegistrations registrations;

    public MissionListener(MissionModule module, Plugin plugin, BukkitRuntimeRegistrations registrations) {
        this.module = module;
        this.customEntityKey = new NamespacedKey(plugin, "custom_entity");
        // la marca que las mazmorras miticas ponen en sus mobs (MythicKeys)
        this.mythicMobKey = new NamespacedKey(plugin, "mythic_mob");
        this.registrations = registrations;
    }

    @EventHandler
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        module.requestPassiveRevalidation(player);
        if (!event.isSneaking()) {
            return;
        }

        Block bedBlock = player.getLocation().clone().subtract(0, 1, 0).getBlock();
        if (!(bedBlock.getBlockData() instanceof Bed bed)) {
            return;
        }

        // A sleeping player sits on one half of the bed; standing on either half counts.
        Block otherHalf = bedBlock.getRelative(bed.getPart() == Bed.Part.HEAD
            ? bed.getFacing().getOppositeFace()
            : bed.getFacing());
        boolean hasSleepingPlayer = player.getWorld().getPlayers().stream()
            .filter(other -> other != player && other.isSleeping())
            .map(other -> other.getLocation().getBlock())
            .anyMatch(block -> block.equals(bedBlock) || block.equals(otherHalf));
        if (hasSleepingPlayer) {
            module.incrementMatchingMissions(player, MissionType.CROUCH_ON_SLEEPING_BED, 1);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            module.requestPassiveRevalidation(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnvilTake(InventoryClickEvent event) {
        // Count the rename when the result is actually taken, not while it is only previewed.
        if (!(event.getInventory() instanceof AnvilInventory)
            || event.getRawSlot() != ANVIL_RESULT_SLOT
            || !takesAnvilResult(event.getAction())
            || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        ItemStack result = event.getCurrentItem();
        if (result == null || result.getType().isAir() || !result.hasItemMeta() || !result.getItemMeta().hasDisplayName()) {
            return;
        }
        if (event.getView() instanceof AnvilView anvil
            && player.getGameMode() != GameMode.CREATIVE
            && player.getLevel() < anvil.getRepairCost()) {
            return;
        }

        module.completeRenameMission(player, result.getType(), result.getItemMeta().getDisplayName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && block != null
            && event.useItemInHand() != Event.Result.DENY
            && event.getItem() != null && event.getItem().getType() == Material.HONEYCOMB) {
            Material before = block.getType();
            Material waxed = Material.matchMaterial("WAXED_" + before.name());
            if (waxed != null) {
                Player player = event.getPlayer();
                registrations.scheduleImmediate("mission-wax-confirm", () -> {
                    if (player.isOnline() && wasWaxed(before, block.getType())) {
                        module.incrementMatchingMissions(player, MissionType.WAX_BLOCK_COUNT, 1);
                    }
                });
            }
        }
    }

    @EventHandler
    public void onInteractRevalidate(PlayerInteractEvent event) {
        module.requestPassiveRevalidation(event.getPlayer());
    }

    static boolean takesAnvilResult(InventoryAction action) {
        return switch (action) {
            case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME, MOVE_TO_OTHER_INVENTORY,
                HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> true;
            default -> false;
        };
    }

    static boolean wasWaxed(Material before, Material after) {
        Material waxed = Material.matchMaterial("WAXED_" + before.name());
        return waxed != null && waxed == after;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Material placed = event.getBlockPlaced().getType();
        module.incrementWhere(player, MissionType.PLACE_BLOCK_COUNT,
            definition -> placed.name().equalsIgnoreCase(String.valueOf(definition.params().get("material"))), 1);
        module.requestPassiveRevalidation(player);
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        Entity victim = event.getEntity();
        Player killer = event.getEntity().getKiller();
        if (killer == null) {
            return;
        }

        Material weapon = killer.getInventory().getItemInMainHand().getType();

        if (victim instanceof Player victimPlayer) {
            module.completeFinalHitMission(killer, weapon);
            if (victimPlayer != killer && module.areTeammates(killer, victimPlayer)) {
                module.recordSameTarget(killer, MissionType.KILL_SAME_TEAMMATE, victimPlayer.getUniqueId().toString());
            }
        } else {
            module.completeMobKillMission(killer, victim.getType().name(), weapon);
        }
        module.recordTargetEvent(killer, MissionType.KILL_TARGET, targetNames(victim));
        recordMythicKill(killer, victim);
        module.recordOutboundProgress(
            killer,
            MissionType.KILL_ENTITY_IN_BIOME,
            biomeKey(victim.getLocation()),
            0.0,
            event.getEntityType().name()
        );
        // Custom entities (Alex's Caves mobs, ...) are vanilla bases tagged in PDC: missions can also name them
        // by that tag (e.g. alexscaves:teletor) without changing what the vanilla type name matches.
        String customTag = event.getEntity().getPersistentDataContainer().get(customEntityKey, PersistentDataType.STRING);
        if (MissionEntityKeys.isCustomKey(customTag)) {
            module.recordOutboundProgress(
                killer, MissionType.KILL_ENTITY_IN_BIOME, biomeKey(event.getEntity().getLocation()), 0.0, customTag);
        }
    }

    private void recordMythicKill(Player killer, Entity victim) {
        String mobId = victim.getPersistentDataContainer().get(mythicMobKey, PersistentDataType.STRING);
        if (mobId == null) {
            return;
        }
        String cultureId = MythicCulture.ofMob(mobId).map(MythicCulture::id).orElse(null);
        module.incrementWhere(killer, MissionType.MYTHIC_MOB_KILL,
            definition -> MythicMissionRules.countsMob(definition.params(), mobId, cultureId), 1);
        if (cultureId != null) {
            module.markWhere(killer, MissionType.MYTHIC_DUNGEON_SET,
                definition -> MythicMissionRules.countsMob(definition.params(), mobId, cultureId), cultureId);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMythicBossDefeated(MythicBossDefeatedEvent event) {
        for (UUID participant : event.participants()) {
            module.creditEvenIfOffline(participant, MissionType.MYTHIC_BOSS_KILL,
                definition -> MythicMissionRules.countsBoss(definition.params(), event.bossId(), event.cultureId()));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        ItemStack item = event.getPlayer().getInventory().getItem(event.getHand());
        if (item == null || item.getType() != Material.NAME_TAG || !item.hasItemMeta() || !item.getItemMeta().hasDisplayName()) {
            return;
        }
        module.completeEntityNameMission(event.getPlayer(), event.getRightClicked(), item.getItemMeta().getDisplayName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event instanceof HarmProbeEvent) {
            return;
        }
        if (event.getDamager() instanceof Player player) {
            module.recordTargetEvent(player, MissionType.HIT_TARGET, targetNames(event.getEntity()));
            module.requestPassiveRevalidation(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemBreak(PlayerItemBreakEvent event) {
        ItemStack broken = event.getBrokenItem();
        if (!MissionTargets.isHelmet(broken.getType()) || !broken.containsEnchantment(Enchantment.BINDING_CURSE)) {
            return;
        }
        module.incrementWhere(event.getPlayer(), MissionType.BREAK_CURSED_HELMET, definition -> {
            Object material = definition.params().get("material");
            return material == null || broken.getType().name().equalsIgnoreCase(String.valueOf(material));
        }, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHorseJump(HorseJumpEvent event) {
        String horseType = event.getEntity().getType().name();
        for (Entity passenger : event.getEntity().getPassengers()) {
            if (passenger instanceof Player rider) {
                module.incrementWhere(rider, MissionType.HORSE_JUMP_COUNT, definition ->
                    horseType.equalsIgnoreCase(String.valueOf(definition.params().getOrDefault("entity", "HORSE"))), 1);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String target = MissionTargets.whisperTarget(event.getMessage());
        if (target == null) {
            return;
        }
        Player receiver = event.getPlayer().getServer().getPlayerExact(target);
        if (receiver == null || receiver == event.getPlayer()) {
            return;
        }
        module.recordSameTarget(event.getPlayer(), MissionType.WHISPER_SAME_PLAYER, receiver.getUniqueId().toString());
    }

    @EventHandler
    public void onEntityToggleGlide(EntityToggleGlideEvent event) {
        if (event.getEntity() instanceof Player player) {
            module.requestPassiveRevalidation(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null || event.getFrom().getBlockX() == event.getTo().getBlockX()
            && event.getFrom().getBlockY() == event.getTo().getBlockY()
            && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;
        Player player = event.getPlayer();
        String biome = biomeKey(event.getTo());
        module.recordOutboundProgress(player, MissionType.VISIT_BIOME, biome, 0.0, null);
        module.recordOutboundProgress(player, MissionType.VISIT_BIOME_SET, biome, 0.0, null);
        module.recordOutboundProgress(
            player, MissionType.ENTER_ENVIRONMENT, player.getWorld().getEnvironment().name(), 0.0, null);
        org.bukkit.Location spawn = player.getWorld().getSpawnLocation();
        double dx = player.getLocation().getX() - spawn.getX();
        double dz = player.getLocation().getZ() - spawn.getZ();
        module.recordOutboundProgress(
            player, MissionType.REACH_DISTANCE_FROM_SPAWN, null, Math.sqrt(dx * dx + dz * dz), null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLootGenerate(LootGenerateEvent event) {
        if (event.getEntity() instanceof Player player && event.getLootTable() != null) {
            module.recordOutboundProgress(
                player, MissionType.OPEN_LOOT_TABLE, event.getLootTable().getKey().toString(), 0.0, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            module.recordOutboundProgress(
                event.getPlayer(), MissionType.CATCH_FISH_IN_BIOME,
                biomeKey(event.getPlayer().getLocation()), 0.0, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        module.flush(event.getPlayer().getUniqueId());
    }

    /** Names a mission {@code target} param can refer to: custom entity id, player name or custom name. */
    private List<String> targetNames(Entity entity) {
        List<String> names = new ArrayList<>(3);
        String customId = entity.getPersistentDataContainer().get(customEntityKey, PersistentDataType.STRING);
        if (customId != null) {
            names.add(customId);
        }
        if (entity instanceof Player player) {
            names.add(player.getName());
        }
        String customName = entity.getCustomName();
        // A name tag must not pass for a custom entity tag (namespace:id).
        if (customName != null && customName.indexOf(':') < 0) {
            names.add(ChatColor.stripColor(customName));
        }
        return names;
    }

    private String biomeKey(org.bukkit.Location location) {
        return location.getBlock().getBiome().getKey().getKey();
    }
}

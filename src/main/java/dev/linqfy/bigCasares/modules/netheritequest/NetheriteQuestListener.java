package dev.linqfy.bigCasares.modules.netheritequest;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;

import java.util.Arrays;
import java.util.Set;

final class NetheriteQuestListener implements Listener {

    private static final Set<Material> NETHERITE_ARMOR = Set.of(
        Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
        Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS);

    private final NetheriteQuestRuntime runtime;
    private final boolean blockSmithingArmor;
    private final double maxStepBlocks;
    private final BukkitRuntimeRegistrations registrations;

    NetheriteQuestListener(NetheriteQuestRuntime runtime, boolean blockSmithingArmor, double maxStepBlocks,
                           BukkitRuntimeRegistrations registrations) {
        this.runtime = runtime;
        this.blockSmithingArmor = blockSmithingArmor;
        this.maxStepBlocks = maxStepBlocks;
        this.registrations = registrations;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer != null && !(event.getEntity() instanceof Player)) {
            runtime.recordKill(killer, event.getEntity().getType().getKey().getKey());
        }
    }

    /** Blocks walked count the same in every dimension: the Nether gives no 8x shortcut. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!runtime.walking(player.getUniqueId())) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() != to.getWorld() || player.isInsideVehicle() || player.isGliding()
            || player.isFlying() || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        double blocks = WalkDistance.horizontal(from.getX(), from.getZ(), to.getX(), to.getZ(), maxStepBlocks);
        if (blocks > 0.0) {
            runtime.recordWalk(player, blocks);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        registrations.scheduleDelayed("netherite-quests-join-delivery", () -> {
            if (player.isOnline()) runtime.deliverPending(player);
        }, 2L);
    }

    /** No recipe may make netherite armor or spend a soul. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        ItemStack result = event.getInventory().getResult();
        if (result != null && NETHERITE_ARMOR.contains(result.getType())) {
            event.getInventory().setResult(null);
            return;
        }
        if (holdsSoul(event.getInventory().getMatrix())) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (event.getResult() != null && NETHERITE_ARMOR.contains(event.getResult().getType())) {
            event.setCancelled(true);
            return;
        }
        if (event.getBlock().getState() instanceof Crafter crafter
            && holdsSoul(crafter.getInventory().getContents())) {
            event.setCancelled(true);
        }
    }

    private static boolean holdsSoul(ItemStack[] inputs) {
        return Arrays.stream(inputs).anyMatch(BossSoulItem::isSoul);
    }

    /** Netherite armor only comes from the quests; netherite tools still upgrade normally. Trims stay allowed. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onSmithing(PrepareSmithingEvent event) {
        if (!blockSmithingArmor) {
            return;
        }
        ItemStack result = event.getResult();
        if (result == null || !NETHERITE_ARMOR.contains(result.getType())) {
            return;
        }
        Recipe recipe = event.getInventory().getRecipe();
        // Trimming keeps the same netherite piece; only a transform that starts from non-netherite armor is blocked.
        if (!(recipe instanceof SmithingTransformRecipe)) {
            return;
        }
        ItemStack base = event.getInventory().getItem(1);
        if (base != null && NETHERITE_ARMOR.contains(base.getType())) {
            return;
        }
        event.setResult(null);
    }
}

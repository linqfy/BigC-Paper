package dev.linqfy.bigCasares.modules.casino;

import dev.linqfy.bigCasares.combat.HarmProbeEvent;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.modules.auth.AuthReadyEvent;
import dev.linqfy.bigCasares.modules.casino.bar.DrinkType;
import dev.linqfy.bigCasares.modules.casino.pit.FightPit;
import dev.linqfy.bigCasares.modules.casino.world.CasinoMenu;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class CasinoListener implements Listener {

    private final CasinoRuntime runtime;
    private final BukkitRuntimeRegistrations registrations;
    private final Set<UUID> restoreAfterDeath = new HashSet<>();

    CasinoListener(CasinoRuntime runtime, BukkitRuntimeRegistrations registrations) {
        this.runtime = runtime;
        this.registrations = registrations;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onInteract(PlayerInteractEntityEvent event) {
        Entity clicked = event.getRightClicked();
        if (!runtime.kit().isCasinoEntity(clicked)) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) {
            runtime.router().dispatch(clicked, event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onInteractAt(PlayerInteractAtEntityEvent event) {
        if (runtime.kit().isCasinoEntity(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (runtime.kit().isCasinoEntity(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onDamage(EntityDamageEvent event) {
        Entity victim = event.getEntity();
        if (event instanceof EntityDamageByEntityEvent byEntity && runtime.kit().isCasinoEntity(byEntity.getDamager())) {
            // Jackpot fireworks and props never hurt anybody.
            event.setCancelled(true);
            return;
        }
        if (runtime.kit().isCasinoEntity(victim)) {
            event.setCancelled(true);
            if (!(event instanceof HarmProbeEvent) && event instanceof EntityDamageByEntityEvent byEntity
                && byEntity.getDamager() instanceof Player player && runtime.collector().isCollector(victim)) {
                runtime.collector().punched(player, victim);
            }
            return;
        }
        if (!(victim instanceof Player player)) {
            return;
        }
        Player attacker = null;
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            if (byEntity.getDamager() instanceof Player damager) {
                attacker = damager;
            } else if (byEntity.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player shooter) {
                attacker = shooter;
            }
        }
        for (Attraction attraction : runtime.attractions()) {
            // A question hurts nobody, so it can never be the hit that ends a fight.
            if (attraction.onPlayerDamage(player, attacker, event instanceof HarmProbeEvent ? 0.0 : event.getFinalDamage())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onHopperPickup(InventoryPickupItemEvent event) {
        if (runtime.kit().isCasinoEntity(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player) || !runtime.kit().isCasinoEntity(event.getDismounted())) {
            return;
        }
        for (Attraction attraction : runtime.attractions()) {
            if (attraction.onDismount(player, event.getDismounted())) {
                return;
            }
        }
    }

    @EventHandler
    void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        try {
            for (Attraction attraction : runtime.attractions()) {
                attraction.onQuit(player);
            }
        } finally {
            runtime.releaseInventoryCustody(player);
        }
        restoreAfterDeath.remove(player.getUniqueId());
        runtime.drinkEffects().forget(player);
        runtime.loans().save();
    }

    @EventHandler(priority = EventPriority.LOW)
    void onJoin(PlayerJoinEvent event) {
        runtime.recover(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onAuthReady(AuthReadyEvent event) {
        runtime.recover(event.player());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        for (Attraction attraction : runtime.attractions()) {
            if (attraction instanceof FightPit pit && pit.onDeath(player)) {
                restoreAfterDeath.add(player.getUniqueId());
                event.getDrops().clear();
                event.getItemsToKeep().clear();
                event.setKeepInventory(false);
                break;
            }
        }
        for (ItemStack drop : event.getDrops()) {
            runtime.drinkEffects().restore(drop);
        }
        runtime.drinkEffects().forget(event.getPlayer());
    }

    @EventHandler
    void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (restoreAfterDeath.remove(player.getUniqueId())) {
            registrations.scheduleDelayed("casino-fight-respawn", () -> {
                if (player.isOnline() && !player.isDead()) {
                    runtime.recover(player);
                }
            }, 1L);
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onConsume(PlayerItemConsumeEvent event) {
        Optional<DrinkType> drink = runtime.drinks().typeOf(event.getItem());
        drink.ifPresent(type -> runtime.drinkEffects().drink(event.getPlayer(), type));
    }

    @EventHandler(ignoreCancelled = true)
    void onChat(AsyncChatEvent event) {
        if (!runtime.drinkEffects().slurring(event.getPlayer().getUniqueId())) {
            return;
        }
        String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
        event.message(Component.text(runtime.drinkEffects().slur(plain)));
    }

    @EventHandler(ignoreCancelled = true)
    void onDrop(PlayerDropItemEvent event) {
        if (runtime.drinkEffects().tripping(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("No encontrás tus cosas para tirarlas..."));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    void onClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CasinoMenu menu) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player && event.getRawSlot() >= 0
                && event.getRawSlot() < menu.size()) {
                menu.dispatch(player, event.getRawSlot(), event.getClick());
            }
            return;
        }
        if (event.getWhoClicked() instanceof Player player && runtime.drinkEffects().tripping(player.getUniqueId())
            && event.getView().getTopInventory().getType() != InventoryType.CRAFTING) {
            // Hidden items must not leave the player's inventory while their models are swapped.
            event.setCancelled(true);
            player.sendActionBar(Component.text("Estás muy duro para ordenar nada."));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CasinoMenu) {
            event.setCancelled(true);
        }
    }

}

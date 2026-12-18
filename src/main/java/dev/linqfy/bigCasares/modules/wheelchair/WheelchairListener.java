package dev.linqfy.bigCasares.modules.wheelchair;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.function.Consumer;

final class WheelchairListener implements Listener {

    /** El daño de caer unos seis bloques, lo que aguanta un caballo sin lastimarse. */
    private static final double CUSHIONED_FALL_DAMAGE = 3.0;

    private final WheelchairRuntime runtime;
    /** Corre algo en el próximo tick, si el módulo sigue activo. */
    private final Consumer<Runnable> nextTick;

    WheelchairListener(WheelchairRuntime runtime, Consumer<Runnable> nextTick) {
        this.runtime = runtime;
        this.nextTick = nextTick;
    }

    // ---------------------------------------------------------------- colocar

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlace(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        ItemStack stack = event.getItem();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || clicked == null || !runtime.isItem(stack)
            || event.useItemInHand() == Event.Result.DENY || event.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        Player player = event.getPlayer();
        if (clicked.getType().isInteractable() && !player.isSneaking()) {
            return; // abre el cofre, la puerta...
        }
        event.setCancelled(true);
        if (!runtime.place(spot(event, clicked, player), player, clicked, event.getBlockFace(), event.getHand())) {
            return;
        }
        player.swingHand(event.getHand());
        if (player.getGameMode() != GameMode.CREATIVE) {
            stack.subtract();
        }
    }

    /** Arriba del bloque, donde se apuntó; contra una pared o un techo, en el bloque de al lado. */
    private static Location spot(PlayerInteractEvent event, Block clicked, Player player) {
        Location point = event.getInteractionPoint();
        Location spot = event.getBlockFace() == BlockFace.UP && point != null
            ? point.clone()
            : clicked.getRelative(event.getBlockFace()).getLocation().add(0.5, 0.0, 0.5);
        spot.setYaw(player.getYaw());
        spot.setPitch(0.0F);
        return spot;
    }

    // ---------------------------------------------------------------- manejar

    /** Reemplaza todo lo que haría el animal: con cualquier cosa en la mano, uno se sienta. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (!runtime.isChair(event.getRightClicked())) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && !event.getPlayer().isSneaking()) {
            runtime.mount(event.getRightClicked(), event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (runtime.isChair(event.getDismounted())) {
            runtime.dismounted(event.getEntity());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        runtime.left(event.getPlayer());
    }

    // ---------------------------------------------------------------- romper

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        Entity chair = event.getEntity();
        DamageCause cause = event.getCause();
        if (!runtime.isChair(chair) || cause == DamageCause.VOID || cause == DamageCause.KILL) {
            return; // el vacío y /kill sí la sacan
        }
        event.setCancelled(true);
        if (WheelchairHits.counts(cause)) {
            boolean creative = event.getDamageSource().getCausingEntity() instanceof Player player
                && player.getGameMode() == GameMode.CREATIVE;
            runtime.hit(chair, event.getDamage(), creative);
        }
    }

    /** Aterrizar de un salto no lastima al que va sentado; caer de más alto que eso, sí. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRiderFall(EntityDamageEvent event) {
        if (event.getCause() == DamageCause.FALL && runtime.isChair(event.getEntity().getVehicle())
            && event.getDamage() <= CUSHIONED_FALL_DAMAGE) {
            event.setCancelled(true);
        }
    }

    /** Un rayo convertiría al chancho en piglin. */
    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (runtime.isChair(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (runtime.isChair(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    /** En el vacío o con /kill no deja chuletas. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent event) {
        if (runtime.isChair(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    // ---------------------------------------------------------------- modelos

    @EventHandler
    public void onAdd(EntityAddToWorldEvent event) {
        Entity entity = event.getEntity();
        if (runtime.isChair(entity)) {
            // al tick siguiente: recién ahí BetterModel puede engancharse a la entidad (si la silla sigue ahí)
            nextTick.accept(() -> runtime.track(entity));
        }
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent event) {
        if (runtime.isChair(event.getEntity())) {
            runtime.forget(event.getEntity());
        }
    }
}

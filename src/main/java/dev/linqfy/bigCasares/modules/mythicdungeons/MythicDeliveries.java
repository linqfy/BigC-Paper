package dev.linqfy.bigCasares.modules.mythicdungeons;

import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.auth.AuthReadyEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Entrega lo que el modulo le da a un jugador (Invocador devuelto o premio de un jefe): ya si esta conectado y su
 * inventario es el real, y si no queda en {@link MythicPendingDeliveries}. "Real" quiere decir que ya paso el login
 * (el inventario de un jugador sin loguear se reemplaza despues por el guardado) y que no esta retenido por otro
 * modulo (duelos, arenas de staff): {@code ready}. Lo guardado se reintenta al entrar, al loguearse, al reaparecer y
 * cada pocos segundos para los conectados. Con el inventario lleno lo que no entra cae a sus pies.
 */
final class MythicDeliveries implements Listener, MythicSummoners.SummonEscrow {

    /** Recibos de los Invocadores descontados, guardados con el inventario del jugador (los ultimos 16). */
    static final NamespacedKey DEBITS = new NamespacedKey("bigcasares", "mythic_summoner_debits");
    private static final int KEPT_RECEIPTS = 16;

    private final Server server;
    private final MythicPendingDeliveries pending;
    private final Function<String, Optional<ItemStack>> catalog;
    private final Logger logger;
    private final Predicate<Player> ready;

    MythicDeliveries(Server server, MythicPendingDeliveries pending, Function<String, Optional<ItemStack>> catalog,
                     Logger logger, Predicate<Player> ready) {
        this.ready = Objects.requireNonNull(ready, "ready");
        this.server = Objects.requireNonNull(server, "server");
        this.pending = Objects.requireNonNull(pending, "pending");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Guarda en garantia el Invocador de una pelea recien invocada (ver {@link MythicPendingDeliveries#escrow}). */
    @Override
    public Optional<UUID> hold(DungeonBossRegistry.Summon summon) {
        return summon.summoner().map(player -> {
            MythicPendingDeliveries.Delivery held = MythicPendingDeliveries.Delivery.summoner(player, summon.culture());
            pending.escrow(summon.bossInstanceId(), held);
            return held.id();
        });
    }

    @Override
    public void debited(Player player, UUID receipt) {
        List<String> receipts = new ArrayList<>(receipts(player));
        receipts.add(receipt.toString());
        while (receipts.size() > KEPT_RECEIPTS) {
            receipts.removeFirst();
        }
        try {
            PlayerDataCheckpoint.save(player, DEBITS, String.join(",", receipts));
        } catch (IOException failure) {
            // sin recibo, tras un crash la garantia se descarta: puede perderse un Invocador, nunca duplicarse
            logger.log(Level.WARNING, "[Mazmorras] No se pudo guardar el recibo del Invocador de "
                + player.getName(), failure);
        }
    }

    /** Los recibos que trae el inventario guardado del jugador. */
    static List<String> receipts(Player player) {
        String raw = player.getPersistentDataContainer().get(DEBITS, PersistentDataType.STRING);
        return raw == null || raw.isBlank() ? List.of() : List.of(raw.split(","));
    }

    /** Termina la garantia: sin derrota el Invocador vuelve a quien lo uso; con derrota se descarta. */
    void settleSummoner(UUID bossInstanceId, boolean defeated) {
        pending.settle(bossInstanceId).filter(held -> !defeated).ifPresent(this::deliver);
    }

    /** Da la entrega ahora si el jugador esta conectado; si no, la guarda para cuando entre. */
    void deliver(MythicPendingDeliveries.Delivery delivery) {
        Player player = server.getPlayer(delivery.playerId());
        if (player != null && canReceive(player) && give(player, delivery, false)) {
            return;
        }
        pending.add(delivery);
        logger.info("[Mazmorras] " + delivery.playerId() + " no estaba conectado: " + describe(delivery)
            + " queda guardado para cuando entre.");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // las garantias de una pelea cortada por un crash: el inventario recien leido del disco dice si el debito se guardo
        int returned = pending.reconcile(player.getUniqueId(), new HashSet<>(receipts(player)));
        if (returned > 0) {
            logger.info("[Mazmorras] Una pelea de " + player.getName() + " quedo cortada por un reinicio: "
                + returned + " Invocador(es) vuelven.");
        }
        claim(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAuthReady(AuthReadyEvent event) {
        claim(event.player());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        claim(event.getPlayer());
    }

    /** Reintento periodico: por ejemplo, quien termina un duelo recupera su inventario sin un evento propio. */
    void retryOnline() {
        for (Player player : server.getOnlinePlayers()) {
            claim(player);
        }
    }

    /** Da lo guardado si el jugador puede recibirlo ahora; si no, sigue guardado. */
    void claim(Player player) {
        if (!canReceive(player)) {
            return;
        }
        for (MythicPendingDeliveries.Delivery delivery : pending.pending(player.getUniqueId())) {
            List<ItemStack> stacks = stacks(delivery);
            if (stacks == null) {
                continue; // el catalogo no puede crear el item ahora: queda pendiente
            }
            if (pending.take(delivery.id())) {
                hand(player, delivery, stacks, true);
            }
        }
    }

    private boolean canReceive(Player player) {
        return player.isOnline() && !player.isDead() && ready.test(player);
    }

    private boolean give(Player player, MythicPendingDeliveries.Delivery delivery, boolean late) {
        List<ItemStack> stacks = stacks(delivery);
        if (stacks == null) {
            return false;
        }
        hand(player, delivery, stacks, late);
        return true;
    }

    private void hand(Player player, MythicPendingDeliveries.Delivery delivery, List<ItemStack> stacks,
                      boolean late) {
        if (delivery.xp() > 0) {
            player.giveExp(delivery.xp());
        }
        for (ItemStack stack : stacks) {
            player.getInventory().addItem(stack).values()
                .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        }
        MythicCulture.MythicBoss boss = delivery.culture().requireBoss();
        String prefix = late ? "§7(mientras no estabas) " : "";
        player.sendMessage(switch (delivery.kind()) {
            case SUMMONER -> prefix + "§eTe devolvimos el Invocador: " + boss.displayName()
                + " §edesapareció sin ser derrotado.";
            case REWARD -> prefix + "§6Puesto #" + delivery.placement() + " contra " + boss.displayName()
                + "§6: §a+" + delivery.xp() + " de experiencia§6 y el botín del jefe.";
        });
    }

    /** Los items de la entrega, o {@code null} si el Invocador no se puede crear ahora. */
    private List<ItemStack> stacks(MythicPendingDeliveries.Delivery delivery) {
        List<ItemStack> stacks = new ArrayList<>();
        if (delivery.kind() == MythicPendingDeliveries.Kind.SUMMONER) {
            Optional<ItemStack> summoner = delivery.culture().summonerItemId().flatMap(catalog);
            if (summoner.isEmpty()) {
                return null;
            }
            stacks.add(summoner.get());
        }
        for (MythicDungeonSettings.RewardItem item : delivery.items()) {
            stacks.add(new ItemStack(item.material(), item.amount()));
        }
        return stacks;
    }

    private static String describe(MythicPendingDeliveries.Delivery delivery) {
        String boss = delivery.culture().requireBoss().id();
        return switch (delivery.kind()) {
            case SUMMONER -> "el Invocador de " + boss;
            case REWARD -> "su premio de " + boss;
        };
    }
}

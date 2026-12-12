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
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
 * cada pocos segundos para los conectados.
 * <p>
 * Toda entrega pasa primero por el diario. Despues se aplican items, experiencia y un recibo con su id, y los tres se
 * guardan juntos en los datos del jugador ({@link PlayerDataCheckpoint}); recien con eso confirmado se borra del
 * diario. Si el proceso se corta antes del guardado no quedo nada y se vuelve a dar; si se corta despues, el recibo
 * guardado dice que los items y la experiencia ya estan y solo se borra el pendiente. Con el inventario sin lugar la
 * entrega espera entera: nada cae al piso, donde no la cubre el recibo.
 */
final class MythicDeliveries implements Listener, MythicSummoners.SummonEscrow {

    /** Recibos de los Invocadores descontados, guardados con el inventario del jugador (los ultimos 16). */
    static final NamespacedKey DEBITS = new NamespacedKey("bigcasares", "mythic_summoner_debits");
    private static final int KEPT_RECEIPTS = 16;
    /** Recibos de las entregas ya aplicadas que todavia pueden figurar en el diario. */
    static final NamespacedKey DELIVERED = new NamespacedKey("bigcasares", "mythic_delivery_receipts");

    /** Guarda el recibo junto con el resto de los datos del jugador y confirma que quedo en disco. */
    @FunctionalInterface
    interface Checkpoint {
        void save(Player player, NamespacedKey key, String receipt) throws IOException;
    }

    private final Server server;
    private final MythicPendingDeliveries pending;
    private final Function<String, Optional<ItemStack>> catalog;
    private final Logger logger;
    private final Predicate<Player> ready;
    private final Checkpoint checkpoint;
    /** Entregas por las que ya se aviso (sin lugar o sin poder guardar), para no repetirlo en cada reintento. */
    private final Set<UUID> warned = new HashSet<>();

    MythicDeliveries(Server server, MythicPendingDeliveries pending, Function<String, Optional<ItemStack>> catalog,
                     Logger logger, Predicate<Player> ready) {
        this(server, pending, catalog, logger, ready, PlayerDataCheckpoint::save);
    }

    MythicDeliveries(Server server, MythicPendingDeliveries pending, Function<String, Optional<ItemStack>> catalog,
                     Logger logger, Predicate<Player> ready, Checkpoint checkpoint) {
        this.checkpoint = Objects.requireNonNull(checkpoint, "checkpoint");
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
        return receipts(player, DEBITS);
    }

    private static List<String> receipts(Player player, NamespacedKey key) {
        String raw = player.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return raw == null || raw.isBlank() ? List.of() : List.of(raw.split(","));
    }

    /** Termina la garantia: sin derrota el Invocador vuelve a quien lo uso; con derrota se descarta. */
    void settleSummoner(UUID bossInstanceId, boolean defeated) {
        if (defeated) {
            pending.settle(bossInstanceId);
        } else {
            pending.release(bossInstanceId).ifPresent(this::handIfPossible);
        }
    }

    /** Anota la entrega en el diario y la da ya si el jugador puede recibirla; si no, espera a que entre. */
    void deliver(MythicPendingDeliveries.Delivery delivery) {
        pending.add(delivery);
        handIfPossible(delivery);
    }

    private void handIfPossible(MythicPendingDeliveries.Delivery delivery) {
        Player player = server.getPlayer(delivery.playerId());
        if (player != null && canReceive(player)) {
            hand(player, delivery, false);
            return;
        }
        logger.info("[Mazmorras] " + delivery.playerId() + " no puede recibirlo ahora: " + describe(delivery)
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
            hand(player, delivery, true);
        }
    }

    private boolean canReceive(Player player) {
        return player.isOnline() && !player.isDead() && ready.test(player);
    }

    private void hand(Player player, MythicPendingDeliveries.Delivery delivery, boolean late) {
        String id = delivery.id().toString();
        List<String> applied = receipts(player, DELIVERED);
        boolean applying = !applied.contains(id);
        if (applying) {
            List<ItemStack> stacks = stacks(delivery);
            if (stacks == null) {
                return; // el catalogo no puede crear el item ahora: queda pendiente
            }
            if (!addAll(player, stacks)) {
                if (warned.add(delivery.id())) {
                    player.sendMessage("§eTenés " + describe(delivery)
                        + " esperando: hacé lugar en el inventario.");
                }
                return;
            }
            if (delivery.xp() > 0) {
                player.giveExp(delivery.xp());
            }
        }
        // solo hacen falta los recibos de lo que el diario todavia tiene
        Set<String> open = new HashSet<>();
        pending.pending(player.getUniqueId()).forEach(entry -> open.add(entry.id().toString()));
        List<String> kept = new ArrayList<>(applied.stream().filter(open::contains).toList());
        if (!kept.contains(id)) {
            kept.add(id);
        }
        try {
            checkpoint.save(player, DELIVERED, String.join(",", kept));
            if (pending.take(delivery.id())) {
                warned.remove(delivery.id());
                announce(player, delivery, late);
            }
        } catch (IOException failure) {
            // queda en el diario; con el recibo puesto el reintento solo vuelve a guardar, sin dar nada de nuevo
            if (warned.add(delivery.id())) {
                logger.log(Level.WARNING, "[Mazmorras] No se pudo confirmar " + describe(delivery) + " de "
                    + player.getName(), failure);
            }
        }
    }

    /** Todo o nada: si algo no entra, el inventario queda como estaba. */
    private static boolean addAll(Player player, List<ItemStack> stacks) {
        if (stacks.isEmpty()) {
            return true;
        }
        PlayerInventory inventory = player.getInventory();
        ItemStack[] before = Arrays.stream(inventory.getStorageContents())
            .map(stack -> stack == null ? null : stack.clone())
            .toArray(ItemStack[]::new);
        for (ItemStack stack : stacks) {
            if (!inventory.addItem(stack.clone()).isEmpty()) {
                inventory.setStorageContents(before);
                return false;
            }
        }
        return true;
    }

    private static void announce(Player player, MythicPendingDeliveries.Delivery delivery, boolean late) {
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

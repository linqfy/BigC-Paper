package dev.linqfy.bigCasares.modules.caichet;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.auth.AuthReadiness;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.logging.Level;

/**
 * Los Pantalones del Ojo, premio del ojo jefe del Sueño: pantalones completamente negros que se ponen como los de
 * armadura (sin dar armadura). Mientras los tenes puestos ves de noche, y en PvP marcan con el brillo de las flechas
 * espectrales a quien le pegas y a quien te pega, durante {@link #GLOW_TICKS} desde el ultimo golpe. Corre cada
 * {@link #PERIOD_TICKS} para la vision nocturna y para entregar los pantalones pendientes.
 */
final class EyePants implements Runnable, Listener {

    static final String ID = "pantalon_ojo";
    /** El brillo dura 20 s desde el ultimo golpe (cada golpe lo renueva). */
    static final int GLOW_TICKS = 20 * 20;
    static final long PERIOD_TICKS = 40;
    /** La vision nocturna se renueva antes de llegar a los 10 s, cuando el juego la empieza a hacer titilar. */
    static final int NIGHT_VISION_TICKS = 20 * 15;
    /** Cada cuanto se dibuja la marca para quien juega desde Bedrock. */
    static final long MARK_PERIOD_TICKS = 10;
    /** Hasta donde se ven las motas de la marca (en bloques). */
    static final double MARK_VIEW_DISTANCE = 48;

    /** Las victorias por entregar y los recibos de las entregadas, en los datos del jugador (ver EyePantsAwards). */
    static final NamespacedKey AWARDS = new NamespacedKey("caichet", "eye_pants_awards");
    static final NamespacedKey RECEIPTS = new NamespacedKey("caichet", "eye_pants_receipts");
    /** La marca de antes (un si/no): se convierte en una adjudicacion al leerla. */
    static final NamespacedKey LEGACY_PENDING = new NamespacedKey("caichet", "eye_pants_pending");

    /** Tick en que se le puso a cada uno la vision nocturna de los pantalones (para reconocer la nuestra). */
    private final Map<UUID, Integer> seeing = new HashMap<>();
    /** Hasta que tick sigue marcado cada jugador. */
    private final Map<UUID, Integer> marked = new HashMap<>();
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final InventoryCustody custody = inFlight::contains;
    private volatile boolean closed;
    private static volatile EyePants active;

    EyePants() {
        this(AsyncPersistence.direct(), Runnable::run);
    }

    EyePants(AsyncPersistence persistence, Executor mainThread) {
        this.persistence = persistence;
        this.mainThread = mainThread;
        active = this;
    }

    InventoryCustody custodyProvider() {
        return custody;
    }

    void shutdown() {
        closed = true;
        if (active == this) {
            active = null;
        }
        persistence.drain(Duration.ofSeconds(10));
        inFlight.clear();
    }

    static ItemStack create() {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Pantalones del Ojo", NamedTextColor.LIGHT_PURPLE)
            .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
            Component.text("Ves en la oscuridad", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
            Component.text("Marca a quien te pega y a quien le pegas", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)));
        meta.getPersistentDataContainer().set(HotelLoot.ITEM_KEY, PersistentDataType.STRING, ID);
        meta.setItemModel(new NamespacedKey("caichet", ID));
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        // van en las piernas como los de armadura (clic derecho o arrastrandolos), dibujados completamente negros
        item.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(EquipmentSlot.LEGS)
            .assetId(Key.key("caichet", ID)).build());
        return item;
    }

    static boolean isPants(ItemStack item) {
        return ID.equals(HotelLoot.idOf(item));
    }

    static boolean wearing(Player player) {
        return isPants(InventoryCore.leggings(player));
    }

    @Override
    public void run() {
        int now = Bukkit.getCurrentTick();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            if (wearing(player)) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, NIGHT_VISION_TICKS, 0, true,
                    false, true));
                seeing.put(id, now);
            } else {
                Integer since = seeing.remove(id);
                if (since != null) {
                    removeOurNightVision(player, now - since);
                }
            }
            if (player.getPersistentDataContainer().has(AWARDS, PersistentDataType.STRING)
                || player.getPersistentDataContainer().has(LEGACY_PENDING, PersistentDataType.BYTE)) {
                deliverPending(player);
            }
        }
    }

    /** Golpe entre jugadores (tambien con flechas): con los pantalones puestos, el otro queda marcado. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = attacker(event.getDamager());
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        if (wearing(attacker)) {
            mark(victim);
        }
        if (wearing(victim)) {
            mark(attacker);
        }
    }

    private void mark(Player player) {
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, GLOW_TICKS, 0, false, false, true));
        marked.put(player.getUniqueId(), Bukkit.getCurrentTick() + GLOW_TICKS);
    }

    /**
     * Bedrock no dibuja el brillo: quienes juegan desde ahi y estan cerca ven motas blancas sobre la cabeza del marcado.
     * Cada marca vence a los {@link #GLOW_TICKS}, este conectado o no.
     */
    void showMarks() {
        int now = Bukkit.getCurrentTick();
        for (Iterator<Map.Entry<UUID, Integer>> entries = marked.entrySet().iterator(); entries.hasNext(); ) {
            Map.Entry<UUID, Integer> entry = entries.next();
            Player target = Bukkit.getPlayer(entry.getKey());
            if (expired(entry.getValue(), now) || target == null || !target.hasPotionEffect(PotionEffectType.GLOWING)) {
                entries.remove();
                continue;
            }
            var head = target.getLocation().add(0, target.getHeight() + 0.5, 0);
            for (Player viewer : Bedrock.in(target.getWorld())) {
                if (!viewer.equals(target) && viewer.canSee(target)
                    && viewer.getLocation().distanceSquared(head) <= MARK_VIEW_DISTANCE * MARK_VIEW_DISTANCE) {
                    viewer.spawnParticle(Particle.DUST, head, 6, 0.1, 0.1, 0.1, 0,
                        new Particle.DustOptions(Color.WHITE, 1.5f), true);
                }
            }
        }
    }

    static boolean expired(int until, int now) {
        return now >= until;
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // la vision nocturna se va sola en 15 s; la marca vence en showMarks
        seeing.remove(event.getPlayer().getUniqueId());
    }

    /** Al apagar el modulo: se saca la vision nocturna que pusieron los pantalones (la de otro origen se queda). */
    void removeAll() {
        int now = Bukkit.getCurrentTick();
        for (Map.Entry<UUID, Integer> entry : seeing.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null) {
                removeOurNightVision(player, now - entry.getValue());
            }
        }
        seeing.clear();
        marked.clear();
    }

    /**
     * Solo la vision nocturna que pusieron los pantalones: se anoto el tick en que se puso, asi que tiene que ser la
     * misma (nivel 0, ambiental, sin particulas) y durarle exactamente lo que le queda a la nuestra. Otra de otro origen
     * (una pocion, otro modulo) no coincide y se queda.
     */
    private static void removeOurNightVision(Player player, int elapsed) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (current != null && isOurs(current.getAmplifier(), current.isAmbient(), current.hasParticles(),
            current.getDuration(), elapsed)) {
            player.removePotionEffect(PotionEffectType.NIGHT_VISION);
        }
    }

    static boolean isOurs(int amplifier, boolean ambient, boolean particles, int duration, int elapsed) {
        int expected = NIGHT_VISION_TICKS - elapsed;
        return amplifier == 0 && ambient && !particles && expected > 0 && Math.abs(duration - expected) <= 1;
    }

    // ------------------------------------------------------------------ entrega

    /** La adjudicacion de una victoria: la misma pelea y el mismo jugador dan siempre el mismo id. */
    static UUID awardId(UUID fight, UUID player) {
        return UUID.nameUUIDFromBytes(("ojo-pantalones:" + fight + ":" + player).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Gano una pelea: anota una adjudicacion mas (cada victoria es un par de pantalones). Se entregan ya afuera del
     * Sueño, al despertar o en la proxima vuelta de {@link #run} si no habia lugar.
     */
    static void award(Player player, UUID fight) {
        EyePantsAwards.add(ledger(player), awardId(fight, player.getUniqueId()));
    }

    /**
     * Entrega los pantalones pendientes que entren. Espera si esta muerto, sigue en el Sueño o su inventario no es el
     * suyo en este momento (login sin terminar, duelo: AuthReadiness), y no tira nada al piso.
     */
    static void deliverPending(Player player) {
        EyePants instance = active;
        if (instance != null) {
            instance.deliverPendingAsync(player);
        } else {
            new EyePants().deliverPendingAsync(player);
        }
    }

    private void deliverPendingAsync(Player player) {
        migrateLegacy(player);
        if (closed || !player.isOnline() || player.isDead() || DreamWorld.isDream(player.getWorld())
            || !AuthReadiness.ready(CaiChetRuntime.plugin(), player, custody)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (inFlight.contains(playerId)) {
            return;
        }
        EyePantsAwards.Ledger ledger = ledger(player);
        Set<UUID> pendingBefore = new java.util.LinkedHashSet<>(ledger.pending());
        if (pendingBefore.isEmpty()) {
            return;
        }
        Set<UUID> receiptsBefore = new java.util.LinkedHashSet<>(ledger.receipts());
        UUID nextAward = null;
        for (UUID candidate : pendingBefore) {
            if (receiptsBefore.contains(candidate)) {
                Set<UUID> cleaned = new java.util.LinkedHashSet<>(pendingBefore);
                cleaned.remove(candidate);
                ledger.setPending(cleaned);
                pendingBefore = cleaned;
            } else {
                nextAward = candidate;
                break;
            }
        }
        if (nextAward == null) {
            return;
        }
        if (InventoryCore.firstEmpty(player) < 0) {
            player.sendActionBar(Component.text("Tenes Pantalones del Ojo esperando: libera lugar en el inventario.",
                NamedTextColor.GRAY));
            return;
        }
        if (!inFlight.add(playerId)) {
            return;
        }
        ItemStack[] storageBefore = InventoryCore.storage(player);
        Set<UUID> receiptsAfter = new java.util.LinkedHashSet<>(receiptsBefore);
        receiptsAfter.add(nextAward);
        receiptsAfter = EyePantsAwards.trim(receiptsAfter, EyePantsAwards.MAX_RECEIPTS);
        Set<UUID> pendingAfter = new java.util.LinkedHashSet<>(pendingBefore);
        pendingAfter.remove(nextAward);
        Set<UUID> rollbackPending = pendingBefore;
        PlayerDataCheckpoint.PendingSave pendingSave;
        try {
            if (!InventoryCore.addItem(player, create()).isEmpty()) {
                throw new IllegalStateException("no entraron los pantalones");
            }
            ledger.setReceipts(receiptsAfter);
            ledger.setPending(pendingAfter);
            String receiptsRaw = player.getPersistentDataContainer().get(RECEIPTS, PersistentDataType.STRING);
            pendingSave = PlayerDataCheckpoint.prepareSave(player, RECEIPTS, receiptsRaw);
        } catch (RuntimeException failure) {
            ledger.setReceipts(receiptsBefore);
            ledger.setPending(rollbackPending);
            InventoryCore.setStorage(player, storageBefore);
            inFlight.remove(playerId);
            CaiChetRuntime.logger().log(Level.WARNING, "[CaiChet] No se pudieron entregar los pantalones de "
                + player.getName() + ", se reintenta", failure);
            return;
        }
        PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((ignored, error) -> {
            inFlight.remove(playerId);
            if (error != null) {
                if (player.isOnline()) {
                    ledger.setReceipts(receiptsBefore);
                    ledger.setPending(rollbackPending);
                    InventoryCore.setStorage(player, storageBefore);
                }
                CaiChetRuntime.logger().log(Level.WARNING, "[CaiChet] No se pudieron entregar los pantalones de "
                    + player.getName() + ", se reintenta", error);
                return;
            }
            if (player.isOnline() && !closed) {
                player.sendMessage(Component.text("Recibiste los Pantalones del Ojo.", NamedTextColor.LIGHT_PURPLE));
                deliverPendingAsync(player);
            }
        }, mainThread);
    }

    /** La marca vieja (un si/no) pasa a ser una adjudicacion con un id que sale del jugador. */
    private static void migrateLegacy(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data.has(LEGACY_PENDING, PersistentDataType.BYTE)) {
            EyePantsAwards.add(ledger(player), awardId(new UUID(0, 0), player.getUniqueId()));
            data.remove(LEGACY_PENDING);
        }
    }

    private static EyePantsAwards.Ledger ledger(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        return new EyePantsAwards.Ledger() {
            @Override
            public Set<UUID> pending() {
                return EyePantsAwards.parse(data.get(AWARDS, PersistentDataType.STRING));
            }

            @Override
            public void setPending(Set<UUID> pending) {
                if (pending.isEmpty()) {
                    data.remove(AWARDS);
                } else {
                    data.set(AWARDS, PersistentDataType.STRING, EyePantsAwards.format(pending));
                }
            }

            @Override
            public Set<UUID> receipts() {
                return EyePantsAwards.parse(data.get(RECEIPTS, PersistentDataType.STRING));
            }

            @Override
            public void setReceipts(Set<UUID> receipts) {
                data.set(RECEIPTS, PersistentDataType.STRING, EyePantsAwards.format(receipts));
            }
        };
    }
}

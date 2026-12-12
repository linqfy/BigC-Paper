package dev.linqfy.bigCasares.modules.brainrot67;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * La solicitud de trabajo que se agranda hasta tapar la pantalla (con su sonido) para los que agarro la explosion de
 * Laburini.
 * <p>
 * Se usa el "camera overlay" de un item en la cabeza, que el cliente estira a toda la pantalla (como la calabaza). El
 * item es solo para la pantalla: se le manda al propio jugador con {@code sendEquipmentChange}, nunca entra en su
 * inventario del servidor, asi que su casco no se toca ni se puede perder.
 * <p>
 * La imagen (textures/misc/solicitud_trabajo*.png) viene del meme clasico de la solicitud de trabajo; la planilla que
 * se ve en el meme lleva el logo de eForms.
 */
final class FragmentJumpscare {

    /** Lo que dura el sonido (6,5 segundos). */
    static final int DURATION_TICKS = 130;
    /** El dano de la explosion actualiza la armadura y pisaria el item falso: se reenvia cada tantos ticks. */
    static final int REFRESH_TICKS = 4;
    /** Hasta donde llega: lo mismo que el dano de una explosion de creeper. */
    static final double RADIUS = 7.0;
    /** En su propio namespace: el pack ya copiado en un servidor no pisa el sounds.json de bigcasares. */
    static final String SOUND = "brainrot67:detonacion";
    /** Cuadros del agrandado antes de la pantalla completa. */
    static final int GROWTH_FRAMES = 20;
    static final int TICKS_PER_FRAME = 1;

    private final Map<UUID, Integer> remaining = new HashMap<>();
    private final ItemStack[] screens = new ItemStack[GROWTH_FRAMES + 1];
    /** La pantalla es solo para Java: en Bedrock el item falso se veria puesto en la cabeza. */
    private final Predicate<UUID> showScreenTo;

    /** A quien se le avisa por cada jugador que agarra una explosion (las misiones). */
    private final Consumer<Player> onScared;

    FragmentJumpscare(Predicate<UUID> showScreenTo, Consumer<Player> onScared) {
        this.showScreenTo = showScreenTo;
        this.onScared = onScared;
    }

    void explosion(Location at) {
        double limit = RADIUS * RADIUS;
        for (Player player : at.getWorld().getPlayers()) {
            if (player.getGameMode() != GameMode.SPECTATOR && !player.isDead()
                && player.getLocation().distanceSquared(at) <= limit) {
                show(player);
                onScared.accept(player);
            }
        }
    }

    void show(Player player) {
        player.playSound(player, SOUND, SoundCategory.HOSTILE, 1.0f, 1.0f);
        if (!showScreenTo.test(player.getUniqueId())) {
            return;
        }
        remaining.put(player.getUniqueId(), DURATION_TICKS);
        player.sendEquipmentChange(player, EquipmentSlot.HEAD, screen(0));
    }

    /** Corre cada tick: pasa los cuadros, mantiene la pantalla puesta y la saca cuando termina. */
    void tick() {
        Iterator<Map.Entry<UUID, Integer>> iterator = remaining.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Integer> entry = iterator.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                iterator.remove();
                continue;
            }
            int left = entry.getValue() - 1;
            if (left <= 0 || player.isDead()) {
                iterator.remove();
                restore(player);
            } else {
                entry.setValue(left);
                int elapsed = DURATION_TICKS - left;
                int frame = frame(elapsed);
                if (frame != frame(elapsed - 1) || elapsed % REFRESH_TICKS == 0) {
                    player.sendEquipmentChange(player, EquipmentSlot.HEAD, screen(frame));
                }
            }
        }
    }

    void forget(Player player) {
        if (remaining.remove(player.getUniqueId()) != null) {
            restore(player);
        }
    }

    void shutdown() {
        for (UUID id : remaining.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                restore(player);
            }
        }
        remaining.clear();
    }

    private static void restore(Player player) {
        ItemStack helmet = player.getInventory().getHelmet();
        player.sendEquipmentChange(player, EquipmentSlot.HEAD, helmet == null ? new ItemStack(Material.AIR) : helmet);
        player.updateInventory();
    }

    /** Que cuadro toca: 0 a {@link #GROWTH_FRAMES} - 1 mientras crece; despues queda la pantalla completa. */
    static int frame(int elapsedTicks) {
        return Math.min(GROWTH_FRAMES, Math.max(0, elapsedTicks) / TICKS_PER_FRAME);
    }

    /** La textura de cada cuadro, relativa a {@code textures/}. */
    static String texture(int frame) {
        return "misc/solicitud_trabajo" + (frame < GROWTH_FRAMES ? "_" + (frame + 1) : "");
    }

    private ItemStack screen(int frame) {
        if (screens[frame] == null) {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            EquippableComponent worn = meta.getEquippable();
            worn.setSlot(EquipmentSlot.HEAD);
            worn.setCameraOverlay(new NamespacedKey("bigcasares", texture(frame)));
            worn.setEquipSound(Sound.INTENTIONALLY_EMPTY); // si no, suena a armadura en cada cuadro
            meta.setEquippable(worn);
            item.setItemMeta(meta);
            screens[frame] = item;
        }
        return screens[frame];
    }
}

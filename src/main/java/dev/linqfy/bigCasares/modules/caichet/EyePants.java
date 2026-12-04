package dev.linqfy.bigCasares.modules.caichet;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Los Pantalones del Ojo, premio del ojo jefe del Sueño: pantalones completamente negros que se ponen como los de
 * armadura (sin dar armadura). Mientras los tenes puestos ves de noche, y en PvP marcan con el brillo de las flechas
 * espectrales a quien le pegas y a quien te pega, durante {@link #GLOW_TICKS} desde el ultimo golpe. Corre cada
 * {@link #PERIOD_TICKS} para la vision nocturna.
 */
final class EyePants implements Runnable, Listener {

    static final String ID = "pantalon_ojo";
    /** El brillo dura 20 s desde el ultimo golpe (cada golpe lo renueva). */
    static final int GLOW_TICKS = 20 * 20;
    static final long PERIOD_TICKS = 40;
    /** La vision nocturna se renueva antes de llegar a los 10 s, cuando el juego la empieza a hacer titilar. */
    static final int NIGHT_VISION_TICKS = 20 * 15;

    /** Quienes tienen la vision nocturna por los pantalones (para sacarsela al quitarselos, y no la de una pocion). */
    private final Set<UUID> seeing = new HashSet<>();

    /** Cada cuanto se dibuja la marca para quien juega desde Bedrock. */
    static final long MARK_PERIOD_TICKS = 10;

    /** A quienes marcaron los pantalones (siguen marcados mientras les dure el brillo). */
    private final Set<UUID> marked = new HashSet<>();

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
        return isPants(player.getInventory().getLeggings());
    }

    @Override
    public void run() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            if (wearing(player)) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, NIGHT_VISION_TICKS, 0, true,
                    false, true));
                seeing.add(id);
            } else if (seeing.remove(id)) {
                removeOurNightVision(player);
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
        marked.add(player.getUniqueId());
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, GLOW_TICKS, 0, false, false, true));
    }

    /** Bedrock no dibuja el brillo: quienes juegan desde ahi ven motas blancas sobre la cabeza del marcado. */
    void showMarks() {
        for (Iterator<UUID> ids = marked.iterator(); ids.hasNext(); ) {
            Player target = Bukkit.getPlayer(ids.next());
            if (target == null) {
                continue; // desconectado: el brillo vuelve con el
            }
            if (!target.hasPotionEffect(PotionEffectType.GLOWING)) {
                ids.remove();
                continue;
            }
            for (Player viewer : Bedrock.in(target.getWorld())) {
                if (!viewer.equals(target) && viewer.canSee(target)) {
                    viewer.spawnParticle(Particle.DUST, target.getLocation().add(0, target.getHeight() + 0.5, 0),
                        6, 0.1, 0.1, 0.1, 0, new Particle.DustOptions(Color.WHITE, 1.5f), true);
                }
            }
        }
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
        seeing.remove(event.getPlayer().getUniqueId());
    }

    /** Al apagar el modulo: se saca la vision nocturna que pusieron los pantalones (la de una pocion se queda). */
    void removeAll() {
        for (UUID id : seeing) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                removeOurNightVision(player);
            }
        }
        seeing.clear();
        marked.clear();
    }

    /** Solo la vision nocturna de los pantalones: ambiental y corta. La de una pocion no es ambiental. */
    private static void removeOurNightVision(Player player) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (current != null && current.isAmbient() && current.getDuration() <= NIGHT_VISION_TICKS) {
            player.removePotionEffect(PotionEffectType.NIGHT_VISION);
        }
    }

    /** Los pantalones que no entraron en el inventario al vencer al ojo: se entregan al despertar. */
    static final NamespacedKey PENDING = new NamespacedKey("caichet", "eye_pants_pending");

    /** Da los pantalones; si no entran, quedan anotados en el jugador para darlos al despertar. */
    static void award(Player player) {
        if (player.getInventory().addItem(create()).isEmpty()) {
            return;
        }
        player.getPersistentDataContainer().set(PENDING, PersistentDataType.BYTE, (byte) 1);
        player.sendMessage(Component.text("Tenes el inventario lleno: los pantalones te esperan al despertar.",
            NamedTextColor.GRAY));
    }

    /** Al despertar (ya en el mundo normal): los pantalones pendientes, al inventario o a los pies. */
    static void deliverPending(Player player) {
        if (!player.getPersistentDataContainer().has(PENDING, PersistentDataType.BYTE)) {
            return;
        }
        player.getPersistentDataContainer().remove(PENDING);
        for (ItemStack rest : player.getInventory().addItem(create()).values()) {
            player.getWorld().dropItem(player.getLocation(), rest);
        }
    }
}

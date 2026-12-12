package dev.linqfy.bigCasares.modules.brainrot67;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.plugin.Plugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

final class FragmentListener implements Listener {

    private final Plugin plugin;
    private final FragmentRuntime runtime;
    private final FragmentItems items;
    private final FragmentJumpscare jumpscare;
    /** A quien se le avisa cuando un jugador mata una entidad (las misiones). */
    private final Consumer<Player> onKill;
    /** Envuelve las tareas para que no corran si el modulo ya se apago. */
    private final UnaryOperator<Runnable> guard;
    private final String pluginNamespace;

    FragmentListener(Plugin plugin, FragmentRuntime runtime, FragmentItems items, FragmentJumpscare jumpscare,
                     Consumer<Player> onKill, UnaryOperator<Runnable> guard) {
        this.plugin = plugin;
        this.runtime = runtime;
        this.items = items;
        this.jumpscare = jumpscare;
        this.onKill = onKill;
        this.guard = guard;
        this.pluginNamespace = new NamespacedKey(plugin, "x").getNamespace();
    }

    // ---------------------------------------------------------------- modelos

    @EventHandler
    public void onAdd(EntityAddToWorldEvent event) {
        Entity entity = event.getEntity();
        if (runtime.kind(entity).isPresent()) {
            // al tick siguiente: recien ahi BetterModel puede engancharse a la entidad
            plugin.getServer().getScheduler().runTask(plugin, guard.apply(() -> {
                if (entity.isValid()) {
                    runtime.track(entity);
                }
            }));
        }
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent event) {
        runtime.forget(event.getEntity());
    }

    // ---------------------------------------------------------------- la explosion de Laburini

    /** Explota sin romper nada y los que agarro ven la solicitud de trabajo. El que explota no deja fragmento. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (runtime.kind(event.getEntity()).filter(FragmentMob.LABURINI::equals).isEmpty()) {
            return;
        }
        event.blockList().clear();
        runtime.exploded(event.getEntity());
        jumpscare.explosion(event.getLocation());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        jumpscare.forget(event.getPlayer());
    }

    // ---------------------------------------------------------------- el fragmento

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent event) {
        if (runtime.kind(event.getEntity()).isEmpty()) {
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        runtime.died(event.getEntity());
        // solo premia si la mato un jugador (a mano, con proyectil o con su lobo): ni caidas, ni lava, ni /kill
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            event.getDrops().add(items.fragment(1));
            event.setDroppedExp(10);
            onKill.accept(killer);
        }
    }

    /** Sin huevos de las gallinas. El drop al morir tambien pasa por este evento: el fragmento se deja caer. */
    @EventHandler(ignoreCancelled = true)
    public void onDrop(EntityDropItemEvent event) {
        if (FragmentPolicy.blocksDrop(runtime.kind(event.getEntity()).isPresent(),
            items.isFragment(event.getItemDrop().getItemStack()))) {
            event.setCancelled(true);
        }
    }

    /** Ni aldeano zombi, ni bruja, ni cerdo zombi por un rayo. */
    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (runtime.kind(event.getEntity()).isPresent()) {
            event.setCancelled(true);
        }
    }

    /** No comercian, no se montan ni se les pone nada. */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (runtime.kind(event.getRightClicked()).isPresent()) {
            event.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- la pechera

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        boolean wearing = items.isChestplate(player.getInventory().getChestplate());
        if (!wearing) {
            return;
        }
        Entity attacker = attacker(event.getDamager());
        event.setDamage(runtime.policy().damage(event.getDamage(), true, vanillaMob(attacker)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExhaustion(EntityExhaustionEvent event) {
        if (event.getEntity() instanceof Player player) {
            boolean wearing = items.isChestplate(player.getInventory().getChestplate());
            event.setExhaustion(runtime.policy().exhaustion(event.getExhaustion(), wearing));
        }
    }

    // ---------------------------------------------------------------- crafteo

    /**
     * El fragmento es una esquirla de amatista por debajo: sin esto armaria bloques de amatista, catalejos y vidrio
     * tintado. Solo sirve para la pechera.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        ItemStack[] matrix = event.getInventory().getMatrix();
        // la pechera no es ingrediente de nada: "repararla" junto a otra de diamante la volveria una comun
        if (usesChestplate(matrix) || usesFragment(matrix) && !isChestplateRecipe(event.getRecipe())) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (event.getBlock().getState(false) instanceof Crafter crafter) {
            ItemStack[] matrix = crafter.getInventory().getContents();
            if (usesChestplate(matrix) || usesFragment(matrix) && !isChestplateRecipe(event.getRecipe())) {
                event.setCancelled(true);
            }
        }
    }

    /**
     * En la mesa de herreria no entra ninguno de los dos: ni mejoras ni decoraciones para la pechera, y el retazo (que
     * es amatista, material de decoracion) no se puede gastar ahi.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        ItemStack[] contents = event.getInventory().getContents();
        if (usesFragment(contents) || usesChestplate(contents)) {
            event.setResult(null);
        }
    }

    /**
     * En el yunque la pechera se puede renombrar, reparar y encantar; lo que no se puede es sacrificarla en el segundo
     * lugar, y el retazo no repara nada.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        ItemStack second = event.getInventory().getItem(1);
        if (items.isChestplate(second) || items.isFragment(second)) {
            event.setResult(null);
        }
    }

    /** Combinar dos items en la piedra de afilar da uno nuevo, sin lo de la pechera. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareGrindstone(PrepareGrindstoneEvent event) {
        ItemStack upper = event.getInventory().getItem(0);
        ItemStack lower = event.getInventory().getItem(1);
        if (upper != null && !upper.isEmpty() && lower != null && !lower.isEmpty()
            && usesChestplate(new ItemStack[] {upper, lower})) {
            event.setResult(null);
        }
    }

    private boolean usesFragment(ItemStack[] matrix) {
        for (ItemStack item : matrix) {
            if (items.isFragment(item)) {
                return true;
            }
        }
        return false;
    }

    private boolean usesChestplate(ItemStack[] matrix) {
        for (ItemStack item : matrix) {
            if (items.isChestplate(item)) {
                return true;
            }
        }
        return false;
    }

    private boolean isChestplateRecipe(Recipe recipe) {
        return recipe instanceof ShapedRecipe shaped && shaped.getKey().equals(items.recipeKey());
    }

    private static Entity attacker(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            return shooter instanceof Entity entity ? entity : null;
        }
        return damager;
    }

    private boolean vanillaMob(Entity attacker) {
        if (attacker == null) {
            return false;
        }
        Set<String> pluginKeys = attacker.getPersistentDataContainer().getKeys().stream()
            .filter(key -> key.getNamespace().equals(pluginNamespace))
            .map(NamespacedKey::getKey).collect(Collectors.toSet());
        return FragmentPolicy.isVanillaMob(attacker instanceof Mob, attacker instanceof Player, pluginKeys);
    }
}

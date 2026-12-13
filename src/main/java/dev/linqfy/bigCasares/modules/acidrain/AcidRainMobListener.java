package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.combat.HarmProbeEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;

/**
 * Bukkit events of the Acid Rain mobs. Identity comes from persistent-data
 * tags, never from a display name. Besides deaths and hits this keeps the
 * vanilla bases from breaking the illusion: no burning in daylight, no husk
 * turning into a zombie in water, and the spitter's arrows become acid.
 */
final class AcidRainMobListener implements Listener {
    private final AcidRainRuntime runtime;

    AcidRainMobListener(AcidRainRuntime runtime) {
        this.runtime = runtime;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        AcidRainMobTagStore store =
            new BukkitAcidRainMobTagStore(event.getEntity().getPersistentDataContainer());
        if (!AcidRainMobIdentity.isAcidRainMob(store)) {
            return;
        }
        runtime.onMobDeath(event.getEntity(), store, event.getDrops());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event instanceof HarmProbeEvent) {
            return;
        }
        LivingEntity attacker = attacker(event);
        if (attacker != null && isAcidMob(attacker)) {
            runtime.onMobAttack(attacker, event.getEntity());
        }
        if (event.getEntity() instanceof LivingEntity victim && isAcidMob(victim)) {
            runtime.onMobHurt(victim);
        }
    }

    /** Daylight would set the spitter (a bogged) on fire; fire from blocks or attacks still works. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSunlight(EntityCombustEvent event) {
        if (!(event instanceof EntityCombustByBlockEvent) && !(event instanceof EntityCombustByEntityEvent)
            && event.getEntity() instanceof LivingEntity living && isAcidMob(living)) {
            event.setCancelled(true);
        }
    }

    /** A husk in water would become a zombie and lose its model and tag. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (event.getEntity() instanceof LivingEntity living && isAcidMob(living)) {
            event.setCancelled(true);
        }
    }

    /** Shearing the spitter (a bogged) would drop vanilla mushrooms. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent event) {
        if (isAcidMob(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (isAcidMob(event.getEntity())
            && runtime.replaceSpitterShot(event.getEntity(), event.getProjectile().getVelocity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (runtime.onAcidSpitHit(event.getEntity(), event.getHitEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        runtime.onEntitiesLoaded(event.getEntities());
    }

    private static LivingEntity attacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof LivingEntity living) {
            return living;
        }
        if (event.getDamager() instanceof Projectile projectile
            && projectile.getShooter() instanceof LivingEntity shooter) {
            return shooter;
        }
        return null;
    }

    private static boolean isAcidMob(Entity entity) {
        return entity != null && AcidRainMobIdentity.isAcidRainMob(
            new BukkitAcidRainMobTagStore(entity.getPersistentDataContainer()));
    }
}

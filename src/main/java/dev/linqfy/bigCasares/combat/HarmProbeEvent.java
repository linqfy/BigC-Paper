package dev.linqfy.bigCasares.combat;

import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Entity;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/**
 * A question, not a hit: raised to learn whether the protections would let {@code damager} hurt {@code victim}.
 * Nothing is damaged. Listeners that protect (that cancel) treat it as any hit; listeners that count, spend, reward
 * or change something must return when the event is one of these.
 */
public final class HarmProbeEvent extends EntityDamageByEntityEvent {
    public HarmProbeEvent(Entity damager, Entity victim, DamageCause cause, DamageSource source) {
        super(damager, victim, cause, source, 1.0);
    }

    /** Raises the question; true when nothing cancelled it. */
    public boolean ask() {
        return callEvent();
    }
}

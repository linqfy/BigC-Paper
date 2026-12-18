package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.event.entity.EntityDamageEvent.DamageCause;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Los golpes que recibió cada silla, con las cuentas del bote vanilla: no hay vida, cada golpe suma diez veces su daño,
 * se descuenta uno por tick y al pasar de cuarenta se rompe.
 */
final class WheelchairHits {

    private static final double DAMAGE_FACTOR = 10.0;
    private static final double BREAK_ABOVE = 40.0;
    /** Lo que también rompe un bote. Caídas, asfixia y ahogo no cuentan. */
    private static final Set<DamageCause> BREAKING = EnumSet.of(
        DamageCause.ENTITY_ATTACK, DamageCause.ENTITY_SWEEP_ATTACK, DamageCause.PROJECTILE,
        DamageCause.ENTITY_EXPLOSION, DamageCause.BLOCK_EXPLOSION, DamageCause.FIRE, DamageCause.LAVA,
        DamageCause.LIGHTNING, DamageCause.SONIC_BOOM, DamageCause.MAGIC, DamageCause.THORNS);

    private final Map<UUID, Hit> hits = new HashMap<>();

    static boolean counts(DamageCause cause) {
        return BREAKING.contains(cause);
    }

    /** Anota el golpe y dice si con ese se rompe. */
    boolean hit(UUID chair, double damage, long tick) {
        Hit last = hits.get(chair);
        double left = last == null ? 0.0 : Math.max(0.0, last.total() - (tick - last.tick()));
        double total = left + damage * DAMAGE_FACTOR;
        if (total > BREAK_ABOVE) {
            hits.remove(chair);
            return true;
        }
        hits.put(chair, new Hit(total, tick));
        return false;
    }

    void forget(UUID chair) {
        hits.remove(chair);
    }

    private record Hit(double total, long tick) {
    }
}

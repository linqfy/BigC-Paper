package dev.linqfy.bigCasares.modules.brainrot67;

import java.util.Collection;
import java.util.Set;

/** Las reglas sin Bukkit: cuando aparece una entidad y cuanto protege la pechera. */
final class FragmentPolicy {

    /** Fragmentos que pide la pechera (una mesa de crafteo llena). */
    static final int FRAGMENTS_PER_CHESTPLATE = 9;
    /** Lo que mob-scaling y la luna de sangre escriben en mobs vanilla. */
    private static final Set<String> BUFF_KEYS = Set.of(
        "mob_scaled", "cursed_mutation", "stolen_item", "split", "special_enemy", "special_enemy_pearl",
        "blood_moon_health", "blood_moon_speed", "blood_moon_extra", "blood_moon_owner");

    private final FragmentSettings settings;

    FragmentPolicy(FragmentSettings settings) {
        this.settings = settings;
    }

    /**
     * @param alive  entidades cargadas en todo el servidor
     * @param nearby entidades cerca del jugador (dentro de nearby-radius)
     * @param roll   numero al azar entre 0 y 1
     */
    boolean shouldSpawn(int alive, int nearby, double roll) {
        return alive < settings.maxAlive() && nearby == 0 && roll < settings.spawnChance();
    }

    /** Cual de las entidades aparece, repartidas por igual. */
    static FragmentMob pick(double roll) {
        FragmentMob[] mobs = FragmentMob.values();
        int index = (int) Math.floor(Math.max(0.0, Math.min(roll, 0.999999)) * mobs.length);
        return mobs[index];
    }

    /**
     * Dano que recibe quien lleva la pechera: solo baja el de mobs vanilla (no el de jugadores, bosses ni mobs de
     * BigCasares).
     */
    double damage(double base, boolean wearing, boolean vanillaMob) {
        return wearing && vanillaMob ? base * settings.mobDamageMultiplier() : base;
    }

    float exhaustion(float base, boolean wearing) {
        return wearing ? (float) (base * settings.hungerMultiplier()) : base;
    }

    /** Nuestras entidades no sueltan nada por su cuenta, salvo su fragmento. */
    static boolean blocksDrop(boolean fragmentEntity, boolean fragmentItem) {
        return fragmentEntity && !fragmentItem;
    }

    /**
     * Un mob es vanilla si no es un jugador y no es de ningun modulo (bosses, eventos, Jeremy, estas mismas
     * entidades). Que mob-scaling o la luna de sangre lo hayan potenciado no cuenta: sigue siendo un mob vanilla.
     *
     * @param pluginKeys las claves con el namespace del plugin en sus datos persistentes, sin el namespace
     */
    static boolean isVanillaMob(boolean isMob, boolean isPlayer, Collection<String> pluginKeys) {
        return isMob && !isPlayer && BUFF_KEYS.containsAll(pluginKeys);
    }
}

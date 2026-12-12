package dev.linqfy.bigCasares.modules.brainrot67;

import org.bukkit.entity.EntityType;

import java.util.Locale;
import java.util.Optional;

/**
 * Las entidades raras que sueltan un fragmento. Cada una es un mob vanilla (el cuerpo que se ve en Bedrock y el que
 * recibe los golpes) con un modelo de BetterModel encima.
 */
enum FragmentMob {
    /** El creeper de trabajo: su cuerpo es un creeper, asi que se acerca y explota. */
    LABURINI("laburini", "§f§lLaburini Creeperini", EntityType.CREEPER, 1.4375),
    CHANCHO_RAYADO("chancho_rayado", "§8§lChancho Rayado", EntityType.PIG, 1.0),
    POLLO_OPA("pollo_opa", "§6§lPollo Opa", EntityType.CHICKEN, 1.125),
    POLLO_ABUENO("pollo_abueno", "§e§lPollo abueno adios master", EntityType.CHICKEN, 0.9375),
    PERUANO("peruano", "§d§lPeruano", EntityType.VILLAGER, 2.15625),
    BOLIVIANO("boliviano", "§a§lBoliviano", EntityType.VILLAGER, 2.0),
    BUKA("buka", "§9§lBuka", EntityType.VILLAGER, 2.28125),
    TIO_JEFFREY("tio_jeffrey", "§7§lTío Jeffrey", EntityType.VILLAGER, 2.0),
    /** Un solo cuerpo con cuatro cabezas. */
    LOS_DEVS("los_devs", "§b§lLos Devs", EntityType.VILLAGER, 2.34375);

    private final String id;
    private final String displayName;
    private final EntityType body;
    private final double modelHeight;

    FragmentMob(String id, String displayName, EntityType body, double modelHeight) {
        this.id = id;
        this.displayName = displayName;
        this.body = body;
        this.modelHeight = modelHeight;
    }

    String id() {
        return id;
    }

    String displayName() {
        return displayName;
    }

    EntityType body() {
        return body;
    }

    /** Hasta donde llega el modelo, en bloques: el nombre va justo arriba. */
    double modelHeight() {
        return modelHeight;
    }

    /** Modelo en src/main/resources/bettermodel/models. */
    String modelKey() {
        return "bigcasares_frag_" + id;
    }

    static Optional<FragmentMob> fromId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        String wanted = id.toLowerCase(Locale.ROOT);
        for (FragmentMob mob : values()) {
            if (mob.id.equals(wanted)) {
                return Optional.of(mob);
            }
        }
        return Optional.empty();
    }
}

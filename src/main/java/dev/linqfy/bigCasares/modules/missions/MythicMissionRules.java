package dev.linqfy.bigCasares.modules.missions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Que mision de mazmorra mitica cuenta una muerte. Los parametros son opcionales: {@code culture} (id de la
 * mazmorra, por ejemplo {@code greek}), {@code mobs} (ids de mob separados por coma o en lista) y {@code boss}
 * (id del jefe, por ejemplo {@code myth-zeus}); sin ninguno vale cualquier mob o jefe mitico.
 */
public final class MythicMissionRules {

    private MythicMissionRules() {
    }

    /** Si la muerte del mob {@code mobId} de la mazmorra {@code cultureId} suma a la mision. */
    public static boolean countsMob(Map<String, Object> params, String mobId, String cultureId) {
        if (mobId == null || mobId.isBlank()) {
            return false;
        }
        List<String> mobs = ids(params.get("mobs"));
        return matchesCulture(params, cultureId) && (mobs.isEmpty() || mobs.contains(normal(mobId)));
    }

    /** Si la caida del jefe {@code bossId} de la mazmorra {@code cultureId} suma a la mision. */
    public static boolean countsBoss(Map<String, Object> params, String bossId, String cultureId) {
        if (bossId == null || bossId.isBlank()) {
            return false;
        }
        Object boss = params.get("boss");
        boolean anyBoss = boss == null || String.valueOf(boss).isBlank();
        return matchesCulture(params, cultureId) && (anyBoss || normal(String.valueOf(boss)).equals(normal(bossId)));
    }

    private static boolean matchesCulture(Map<String, Object> params, String cultureId) {
        Object culture = params.get("culture");
        if (culture == null || String.valueOf(culture).isBlank()) {
            return true;
        }
        return cultureId != null && normal(String.valueOf(culture)).equals(normal(cultureId));
    }

    private static List<String> ids(Object raw) {
        List<String> ids = new ArrayList<>();
        if (raw instanceof Collection<?> values) {
            for (Object value : values) {
                addIds(ids, String.valueOf(value));
            }
        } else if (raw != null) {
            addIds(ids, String.valueOf(raw));
        }
        return ids;
    }

    private static void addIds(List<String> ids, String raw) {
        for (String part : raw.split(",")) {
            if (!part.isBlank()) {
                ids.add(normal(part));
            }
        }
    }

    private static String normal(String id) {
        return id.trim().toLowerCase(Locale.ROOT);
    }
}

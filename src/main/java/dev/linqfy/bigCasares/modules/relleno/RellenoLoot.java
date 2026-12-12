package dev.linqfy.bigCasares.modules.relleno;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** Decide qué relleno trae un cofre: nunca más de dos objetos, y nunca el mismo dos veces. */
final class RellenoLoot {

    private final RellenoSettings settings;

    RellenoLoot(RellenoSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** Los cofres que genera el mundo en sus estructuras; no el cofre de bonificación ni las bóvedas. */
    static boolean isStructureChest(String namespace, String key) {
        return "minecraft".equals(namespace)
            && key != null
            && key.startsWith("chests/")
            && !key.equals("chests/spawn_bonus_chest")
            && !key.startsWith("chests/trial_chambers/reward");
    }

    List<RellenoItem> roll(RandomGenerator random) {
        List<RellenoItem> result = new ArrayList<>(RellenoSettings.HARD_MAX_PER_CHEST);
        if (settings.maxPerChest() < 1 || random.nextDouble() >= settings.chestChance()) {
            return result;
        }
        RellenoItem[] items = RellenoItem.values();
        RellenoItem first = items[random.nextInt(items.length)];
        result.add(first);
        if (settings.maxPerChest() >= 2 && random.nextDouble() < settings.secondChance()) {
            RellenoItem second = items[random.nextInt(items.length - 1)];
            if (second.ordinal() >= first.ordinal()) {
                second = items[second.ordinal() + 1];
            }
            result.add(second);
        }
        return result;
    }
}

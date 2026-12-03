package dev.linqfy.bigCasares.modules.netheritequest;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * "Alma de Boss": dropped to the top three damage dealers of a boss; it remembers which boss it came from. A boss
 * may give its soul its own look ({@link Appearance}): the item model of an object of that boss, named in the lore.
 * It stays an echo shard either way, so every soul activates the netherite quests alike.
 */
public final class BossSoulItem {

    /** The look of one boss's soul: its item model and the object it is (for example a dinosaur bone). */
    public record Appearance(NamespacedKey itemModel, String object) {
        public Appearance {
            Objects.requireNonNull(itemModel, "itemModel");
            Objects.requireNonNull(object, "object");
        }
    }

    private final NamespacedKey bossKey;
    private final Map<String, Appearance> appearances;

    public BossSoulItem(NamespacedKey bossKey) {
        this(bossKey, Map.of());
    }

    /** @param appearances looks by boss id, read on every soul made (a live map other modules fill) */
    public BossSoulItem(NamespacedKey bossKey, Map<String, Appearance> appearances) {
        this.bossKey = Objects.requireNonNull(bossKey, "bossKey");
        this.appearances = Objects.requireNonNull(appearances, "appearances");
    }

    public ItemStack create(String bossId, String bossName, int amount) {
        ItemStack stack = new ItemStack(Material.ECHO_SHARD, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName("§5§lAlma de " + bossName);
        Appearance appearance = appearances.get(bossId);
        List<String> lore = new ArrayList<>();
        if (appearance != null) {
            meta.setItemModel(appearance.itemModel());
            lore.add("§d" + appearance.object());
        }
        lore.addAll(List.of(
            "§7Se gana quedando en el top 3 de daño.",
            "§7Activa una misión de armadura de netherita.",
            "§8Cada boss sirve para una sola pieza.",
            "§8Boss: " + bossId));
        meta.setLore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, bossId);
        stack.setItemMeta(meta);
        return stack;
    }

    public Optional<String> bossOf(ItemStack stack) {
        if (stack == null || stack.getType() != Material.ECHO_SHARD || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(stack.getItemMeta().getPersistentDataContainer()
            .get(bossKey, PersistentDataType.STRING));
    }
}

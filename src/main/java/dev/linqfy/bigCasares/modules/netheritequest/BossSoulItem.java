package dev.linqfy.bigCasares.modules.netheritequest;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** "Alma de Boss": dropped to the top three damage dealers of a boss; it remembers which boss it came from. */
public final class BossSoulItem {

    /** Item models (assets/bigcasares) of the bosses whose soul has its own texture; the rest look like an echo shard. */
    private static final Map<String, String> MODELS = Map.of("mutango", "alma_mutango", "don-pollo", "alma_don_pollo");

    /** The key every soul carries; fixed so other modules can recognise souls without the quest module running. */
    private static final NamespacedKey SOUL_KEY = new NamespacedKey("bigcasares", "boss_soul");

    private final NamespacedKey bossKey;

    public BossSoulItem(NamespacedKey bossKey) {
        this.bossKey = Objects.requireNonNull(bossKey, "bossKey");
    }

    public ItemStack create(String bossId, String bossName, int amount) {
        ItemStack stack = new ItemStack(Material.ECHO_SHARD, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName("§5§lAlma de " + bossName);
        meta.setLore(List.of(
            "§7Se gana quedando en el top 3 de daño.",
            "§7Activa una misión de armadura de netherita.",
            "§8Cada boss sirve para una sola pieza.",
            "§8Boss: " + bossId));
        meta.setEnchantmentGlintOverride(true);
        modelFor(bossId).ifPresent(model -> meta.setItemModel(new NamespacedKey("bigcasares", model)));
        meta.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, bossId);
        stack.setItemMeta(meta);
        return stack;
    }

    /**
     * Souls are built on echo shards, so every feature that spends, converts or drops echo shards by material has to
     * skip them.
     */
    public static boolean isSoul(ItemStack stack) {
        return stack != null && stack.getType() == Material.ECHO_SHARD && stack.hasItemMeta()
            && stack.getItemMeta().getPersistentDataContainer().has(SOUL_KEY, PersistentDataType.STRING);
    }

    static Optional<String> modelFor(String bossId) {
        return Optional.ofNullable(MODELS.get(bossId));
    }

    public Optional<String> bossOf(ItemStack stack) {
        if (stack == null || stack.getType() != Material.ECHO_SHARD || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        return Optional.ofNullable(stack.getItemMeta().getPersistentDataContainer()
            .get(bossKey, PersistentDataType.STRING));
    }
}

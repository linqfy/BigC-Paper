package dev.linqfy.bigCasares.modules.netheritequest;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Marks a netherite armor piece as belonging to the player who completed its quest.
 *
 * <p>The owner is stored in the item's persistent data, so the binding survives restarts, trims, anvils and
 * smithing. The armor may still drop on death; only its owner can pick it up again, and it cannot be traded,
 * dropped by hand or stored in containers.</p>
 */
public final class SoulboundArmor {

    private static final NamespacedKey OWNER_KEY = new NamespacedKey("bigcasares", "soulbound_owner");
    private static final Set<Material> ARMOR = Set.of(
        Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
        Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS);

    private SoulboundArmor() {
    }

    /** Names the piece and binds it to {@code owner}. */
    public static ItemStack bind(ItemStack stack, String displayName, UUID owner, String ownerName) {
        Objects.requireNonNull(stack, "stack");
        Objects.requireNonNull(owner, "owner");
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            throw new IllegalStateException("Item without metadata: " + stack.getType());
        }
        meta.setDisplayName(displayName);
        List<String> lore = new ArrayList<>();
        lore.add("§7Ganada en una misión de netherita.");
        lore.add("§7Vinculada a §f" + (ownerName == null || ownerName.isBlank() ? "desconocido" : ownerName) + "§7.");
        lore.add("§8No se puede comerciar ni guardar.");
        meta.setLore(lore);
        meta.getPersistentDataContainer().set(OWNER_KEY, PersistentDataType.STRING, owner.toString());
        stack.setItemMeta(meta);
        return stack;
    }

    /** Whether this stack carries a soulbound owner. */
    public static boolean isSoulbound(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR || !stack.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(OWNER_KEY, PersistentDataType.STRING);
    }

    /** The player this piece belongs to, if it is soulbound and the stored id is valid. */
    public static Optional<UUID> ownerOf(ItemStack stack) {
        if (!isSoulbound(stack)) {
            return Optional.empty();
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        String raw = meta.getPersistentDataContainer().get(OWNER_KEY, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** Whether {@code stack} is soulbound to {@code playerId}. */
    public static boolean belongsTo(ItemStack stack, UUID playerId) {
        return playerId != null && ownerOf(stack).filter(playerId::equals).isPresent();
    }

    /** Copies the binding from a smithed/anvil/grindstone input to its result, if the input was bound. */
    public static void copyOwner(ItemStack source, ItemStack result) {
        if (source == null || result == null || !ARMOR.contains(result.getType())) {
            return;
        }
        Optional<UUID> owner = ownerOf(source);
        if (owner.isEmpty() || isSoulbound(result)) {
            return;
        }
        ItemMeta meta = result.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(OWNER_KEY, PersistentDataType.STRING, owner.get().toString());
        result.setItemMeta(meta);
    }
}

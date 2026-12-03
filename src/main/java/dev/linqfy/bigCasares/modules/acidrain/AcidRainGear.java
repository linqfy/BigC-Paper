package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The acid rain gear of the item catalog: the umbrella (a roof in either hand), the gas mask and the acid suit (their
 * own protection on top of the armour's, and the acid cannot eat them) and the antacid (drunk, it washes the acid off).
 * Items are told apart by their catalog id, never by material: the gear is leather and carrot-on-a-stick underneath.
 */
final class AcidRainGear {
    static final String UMBRELLA = "acid_umbrella";
    static final String GAS_MASK = "gas_mask";
    static final String SUIT = "acid_suit";
    static final String ANTACID = "antacid";
    static final double MASK_PROTECTION = 35.0;
    static final double SUIT_PROTECTION = 40.0;
    /** Ticks of rain the umbrella keeps off for each point of durability it loses. */
    static final long UMBRELLA_WEAR_TICKS = 60L;
    /** Health the antacid gives back (two hearts). */
    static final double ANTACID_HEAL = 4.0;

    private final Function<ItemStack, Optional<String>> idOf;

    AcidRainGear(Function<ItemStack, Optional<String>> idOf) {
        this.idOf = Objects.requireNonNull(idOf, "idOf");
    }

    /** The catalog id of a stack, or null when it is not a catalog item. */
    String id(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return null;
        return idOf.apply(stack).orElse(null);
    }

    boolean is(ItemStack stack, String id) {
        return id.equals(id(stack));
    }

    /** The gas mask and the acid suit: the rain's corrosion and the corroded zombie's blows leave them alone. */
    boolean acidProof(ItemStack stack) {
        String id = id(stack);
        return GAS_MASK.equals(id) || SUIT.equals(id);
    }

    /** Protection from the armour groups plus the gear worn in its own slot, at most 100. */
    double protection(Player player, double armour) {
        return combine(armour, is(player.getInventory().getHelmet(), GAS_MASK),
            is(player.getInventory().getChestplate(), SUIT));
    }

    static double combine(double armour, boolean mask, boolean suit) {
        double total = Math.max(0.0, armour) + (mask ? MASK_PROTECTION : 0.0) + (suit ? SUIT_PROTECTION : 0.0);
        return Math.min(100.0, total);
    }

    /** The hand holding an umbrella (the off hand first), or null. */
    EquipmentSlot umbrellaHand(Player player) {
        if (is(player.getInventory().getItemInOffHand(), UMBRELLA)) return EquipmentSlot.OFF_HAND;
        if (is(player.getInventory().getItemInMainHand(), UMBRELLA)) return EquipmentSlot.HAND;
        return null;
    }
}

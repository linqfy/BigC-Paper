package dev.linqfy.bigCasares.modules.brainrot67;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * El fragmento y la Pechera del Coleccionista. Las texturas estan en resourcepack/java/assets/bigcasares
 * (items/, models/item/, equipment/ y textures/); en Bedrock se ven como el item vanilla de abajo.
 */
final class FragmentItems {

    static final String FRAGMENT = "fragmento_coleccion";
    static final String CHESTPLATE = "pechera_coleccionista";
    /** Lo mismo que una pechera de netherite: armadura, dureza, resistencia al empuje y durabilidad. */
    static final double NETHERITE_ARMOR = 8.0;
    static final double NETHERITE_TOUGHNESS = 3.0;
    static final double NETHERITE_KNOCKBACK_RESISTANCE = 0.1;
    static final int NETHERITE_DURABILITY = 592;

    private final NamespacedKey itemKey;
    private final NamespacedKey recipeKey;
    private final NamespacedKey armorKey;
    private final NamespacedKey toughnessKey;
    private final NamespacedKey knockbackKey;

    FragmentItems(Plugin plugin) {
        this.itemKey = new NamespacedKey(plugin, "fragment_item");
        this.recipeKey = new NamespacedKey(plugin, "pechera_coleccionista");
        this.armorKey = new NamespacedKey(plugin, "pechera_coleccionista_armor");
        this.toughnessKey = new NamespacedKey(plugin, "pechera_coleccionista_toughness");
        this.knockbackKey = new NamespacedKey(plugin, "pechera_coleccionista_knockback");
    }

    NamespacedKey recipeKey() {
        return recipeKey;
    }

    ItemStack fragment(int amount) {
        ItemStack item = new ItemStack(Material.AMETHYST_SHARD, Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("bigcasares", FRAGMENT));
        meta.setDisplayName("§d§lRetazo de Tela");
        meta.setLore(List.of(
            "§7Lo suelta una entidad rara al morir.",
            "§7Juntá " + FragmentPolicy.FRAGMENTS_PER_CHESTPLATE + " en una mesa de crafteo",
            "§7para armar la §6Pechera del Coleccionista§7."));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, FRAGMENT);
        item.setItemMeta(meta);
        return item;
    }

    ItemStack chestplate() {
        // una pechera de diamante por debajo: en Bedrock se ve como tal y no se tiñe ni se lava como la de cuero
        ItemStack item = new ItemStack(Material.DIAMOND_CHESTPLATE);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("bigcasares", CHESTPLATE));
        // puesta se ve con su capa (resourcepack/java/assets/bigcasares/equipment/pechera_coleccionista.json)
        EquippableComponent worn = meta.getEquippable();
        worn.setSlot(EquipmentSlot.CHEST);
        worn.setModel(new NamespacedKey("bigcasares", CHESTPLATE));
        meta.setEquippable(worn);
        meta.setDisplayName("§6§lPechera del Coleccionista");
        meta.setLore(List.of(
            "§7Hecha con los " + FragmentPolicy.FRAGMENTS_PER_CHESTPLATE + " fragmentos.",
            "§aProtege como una de netherite.",
            "§aMenos daño de los mobs.",
            "§aDa menos hambre."));
        // los modificadores reemplazan los de diamante: protege como una de netherite
        chest(meta, Attribute.ARMOR, armorKey, NETHERITE_ARMOR);
        chest(meta, Attribute.ARMOR_TOUGHNESS, toughnessKey, NETHERITE_TOUGHNESS);
        chest(meta, Attribute.KNOCKBACK_RESISTANCE, knockbackKey, NETHERITE_KNOCKBACK_RESISTANCE);
        if (meta instanceof Damageable damageable) {
            damageable.setMaxDamage(NETHERITE_DURABILITY);
        }
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, CHESTPLATE);
        item.setItemMeta(meta);
        return item;
    }

    private static void chest(ItemMeta meta, Attribute attribute, NamespacedKey key, double amount) {
        meta.addAttributeModifier(attribute,
            new AttributeModifier(key, amount, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.CHEST));
    }

    ShapedRecipe recipe() {
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, chestplate());
        recipe.shape("FFF", "FFF", "FFF");
        recipe.setIngredient('F', new RecipeChoice.ExactChoice(fragment(1)));
        return recipe;
    }

    boolean isFragment(ItemStack item) {
        return FRAGMENT.equals(idOf(item));
    }

    boolean isChestplate(ItemStack item) {
        return CHESTPLATE.equals(idOf(item));
    }

    private String idOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }
}

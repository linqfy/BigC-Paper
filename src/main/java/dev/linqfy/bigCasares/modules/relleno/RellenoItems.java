package dev.linqfy.bigCasares.modules.relleno;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Optional;

/**
 * Arma los objetos de relleno. Todos son relojes por debajo (ninguna receta vanilla usa relojes y los aldeanos no
 * los compran), con su propio item_model; lo que hacen lo ponen sus componentes.
 */
final class RellenoItems {

    static final Material BASE = Material.CLOCK;
    static final String NOTHING_LORE = "No hace nada, es relleno para el server este cacoso";
    /** Un casco de cuero da 1 de armadura; lo que se pone da la mitad. */
    static final double WEARABLE_ARMOR = 0.5;
    /** Lo mismo que una manzana. */
    static final int FOOD_NUTRITION = 4;
    static final float FOOD_SATURATION = 2.4f;
    static final float CONSUME_SECONDS = 1.6f;
    /** Una pitada larga. */
    static final float SMOKE_SECONDS = 2.4f;

    private final Plugin plugin;
    private final NamespacedKey idKey;

    RellenoItems(Plugin plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "relleno_item");
    }

    ItemStack create(RellenoItem item, int amount) {
        ItemStack stack = new ItemStack(BASE);
        stack.setData(DataComponentTypes.ITEM_MODEL, Key.key(RellenoItem.NAMESPACE, item.id()));
        switch (item.kind()) {
            case WEARABLE -> {
                stack.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
                stack.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(EquipmentSlot.HEAD)
                    .equipSound(Key.key("minecraft", "item.armor.equip_leather"))
                    .build());
            }
            case FOOD -> {
                stack.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                    .consumeSeconds(CONSUME_SECONDS)
                    .animation(ItemUseAnimation.EAT)
                    .sound(Key.key("minecraft", "entity.generic.eat"))
                    .build());
                stack.setData(DataComponentTypes.FOOD, FoodProperties.food()
                    .nutrition(FOOD_NUTRITION).saturation(FOOD_SATURATION).build());
            }
            case DRINK -> stack.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds(CONSUME_SECONDS)
                .animation(ItemUseAnimation.DRINK)
                .sound(Key.key("minecraft", "entity.generic.drink"))
                .hasConsumeParticles(false)
                .build());
            case SMOKE -> stack.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds(SMOKE_SECONDS)
                .animation(ItemUseAnimation.EAT)
                .sound(Key.key("minecraft", "block.candle.extinguish"))
                .hasConsumeParticles(false)
                .build());
            case READ, JUNK -> {
            }
        }
        stack.editMeta(meta -> {
            meta.itemName(Component.text(item.displayName(), NamedTextColor.WHITE));
            meta.lore(List.of(line(lore(item))));
            if (item.kind() == RellenoItem.Kind.WEARABLE) {
                meta.addAttributeModifier(Attribute.ARMOR, new AttributeModifier(
                    new NamespacedKey(plugin, "relleno_" + item.id() + "_armadura"), WEARABLE_ARMOR,
                    AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.HEAD));
            }
            meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, item.id());
        });
        stack.setAmount(Math.max(1, Math.min(amount, stack.getMaxStackSize())));
        return stack;
    }

    Optional<RellenoItem> identify(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        return RellenoItem.byId(stack.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING));
    }

    static String lore(RellenoItem item) {
        return switch (item.kind()) {
            case WEARABLE -> "Se pone en la cabeza.";
            case FOOD -> "Llena lo mismo que una manzana.";
            case SMOKE -> "Pega fuerte. Muy fuerte.";
            case READ -> "Click derecho para leer una frase.";
            case DRINK, JUNK -> NOTHING_LORE;
        };
    }

    private static Component line(String text) {
        return Component.text(text, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
    }
}

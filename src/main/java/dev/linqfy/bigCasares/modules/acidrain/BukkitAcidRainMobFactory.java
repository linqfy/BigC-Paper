package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Bogged;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Spider;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Thin Bukkit mapping from {@link AcidRainMobType} to its vanilla base and
 * attributes. {@link #prepare} runs inside the spawn call, before the mob
 * exists in the world, so other listeners (MobScaling) already see the PDC
 * tag and the final stats. Identity stays in PDC rather than a custom name so
 * routine deaths are not broadcast to the console.
 */
final class BukkitAcidRainMobFactory {

    private BukkitAcidRainMobFactory() {
    }

    static Class<? extends Mob> entityClassFor(AcidRainMobType type) {
        return switch (type) {
            case CRAWLER -> Spider.class;
            case BRUTE -> Husk.class;
            case SPITTER -> Bogged.class;
        };
    }

    static void prepare(Mob mob, AcidRainMobType type, AcidRainMobStats stats) {
        AcidRainMobIdentity.tag(new BukkitAcidRainMobTagStore(mob.getPersistentDataContainer()), type);
        setAttribute(mob, Attribute.MAX_HEALTH, stats.health());
        setAttribute(mob, Attribute.ATTACK_DAMAGE, stats.damage());
        setAttribute(mob, Attribute.MOVEMENT_SPEED, stats.speed());
        setAttribute(mob, Attribute.KNOCKBACK_RESISTANCE, stats.knockbackResistance());
        AttributeInstance health = mob.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            mob.setHealth(health.getValue());
        }
        mob.setCustomName(null);
        mob.setCustomNameVisible(false);
        mob.setCanPickupItems(false);
        // Storm mobs are temporary: they melt at the end of the storm and must not pile up on disk.
        mob.setRemoveWhenFarAway(true);
        if (mob instanceof Husk husk) {
            husk.setShouldBurnInDay(false);
        }
        EntityEquipment equipment = mob.getEquipment();
        if (mob instanceof Bogged) {
            // Spawned without randomized data, the bogged has no bow and would only melee;
            // the bow switches it to the ranged AI whose shots become acid.
            equipment.setItemInMainHand(new ItemStack(Material.BOW));
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot != EquipmentSlot.BODY && slot != EquipmentSlot.SADDLE) {
                // The spitter keeps its bow for the ranged AI but never drops it.
                equipment.setDropChance(slot, 0.0f);
            }
        }
    }

    private static void setAttribute(LivingEntity entity, Attribute attribute, double value) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }
}

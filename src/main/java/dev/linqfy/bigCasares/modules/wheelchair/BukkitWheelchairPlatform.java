package dev.linqfy.bigCasares.modules.wheelchair;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.BoundingBox;

import java.util.List;

final class BukkitWheelchairPlatform implements WheelchairPlatform {

    /** Con esta escala el punto donde se sienta el jugador coincide con el asiento del modelo. */
    private static final double BODY_SCALE = 0.831;
    /** Con menos de un corazón entero el cliente no dibuja vida de montura, y se sigue viendo la comida. */
    private static final double NO_HEARTS = 1.0;
    /** Sube un bloque sin saltar, como un caballo. */
    private static final double STEP_HEIGHT = 1.0;

    @Override
    public long currentTick() {
        return Bukkit.getCurrentTick();
    }

    @Override
    public List<World> worlds() {
        return Bukkit.getWorlds();
    }

    @Override
    public boolean allowPlacement(Entity chair, Player player, Block against, BlockFace face, EquipmentSlot hand) {
        EntityPlaceEvent event = new EntityPlaceEvent(chair, player, against, face, hand);
        Bukkit.getPluginManager().callEvent(event);
        return !event.isCancelled();
    }

    @Override
    public void dress(LivingEntity chair) {
        chair.customName(Component.translatable("item.bigcasares.wheelchair", "Silla de Ruedas"));
        setBase(chair, Attribute.SCALE, BODY_SCALE);
        setBase(chair, Attribute.STEP_HEIGHT, STEP_HEIGHT);
        setBase(chair, Attribute.MAX_HEALTH, NO_HEARTS);
        chair.setHealth(NO_HEARTS);
    }

    @Override
    public boolean isClear(World world, BoundingBox body) {
        return !world.hasCollisionsIn(body);
    }

    @Override
    public void face(LivingEntity chair, float yaw) {
        chair.setRotation(yaw, 0.0F);
        chair.setBodyYaw(yaw);
    }

    private static void setBase(LivingEntity entity, Attribute attribute, double value) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    @Override
    public void placed(Location at) {
        at.getWorld().playSound(at, Sound.BLOCK_METAL_PLACE, SoundCategory.NEUTRAL, 1.0F, 1.0F);
    }

    @Override
    public void hurt(Location at) {
        at.getWorld().playSound(at, Sound.BLOCK_METAL_HIT, SoundCategory.NEUTRAL, 1.0F, 0.9F);
    }

    @Override
    public void broke(Location at) {
        at.getWorld().playSound(at, Sound.BLOCK_METAL_BREAK, SoundCategory.NEUTRAL, 1.0F, 1.0F);
        at.getWorld().spawnParticle(Particle.BLOCK, at.clone().add(0.0, 0.5, 0.0), 24, 0.3, 0.3, 0.3,
            Material.IRON_BLOCK.createBlockData());
    }

    @Override
    public void jumped(Location at) {
        at.getWorld().playSound(at, Sound.ENTITY_SLIME_JUMP, SoundCategory.NEUTRAL, 1.0F, 1.0F);
    }

    @Override
    public void noRoom(Player player) {
        player.sendActionBar(Component.text("No hay lugar para la silla acá.", NamedTextColor.RED));
    }
}

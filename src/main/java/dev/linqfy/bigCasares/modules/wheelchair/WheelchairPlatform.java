package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.BoundingBox;

import java.util.List;

/** Lo que la silla le pide al servidor, aparte para poder probar el resto sin un Paper corriendo. */
interface WheelchairPlatform {

    long currentTick();

    List<World> worlds();

    /** Avisa la colocación a las protecciones, como un bote: {@code false} si alguna la cancela. */
    boolean allowPlacement(Entity chair, Player player, Block against, BlockFace face, EquipmentSlot hand);

    /** Nombre, tamaño, escalón y vida del animal que hace de silla. */
    void dress(LivingEntity chair);

    /** Si en ese lugar no hay bloques que choquen. */
    boolean isClear(World world, BoundingBox body);

    /** Gira la silla y su cuerpo hacia donde mira el que maneja. */
    void face(LivingEntity chair, float yaw);

    void placed(Location at);

    void hurt(Location at);

    void broke(Location at);

    void jumped(Location at);

    void noRoom(Player player);
}

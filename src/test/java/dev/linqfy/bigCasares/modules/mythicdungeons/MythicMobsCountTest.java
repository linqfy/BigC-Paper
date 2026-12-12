package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MythicMobsCountTest {

    @Test
    void onlyTheWorldQueryAroundTheSpawnIsWalkedAndTheCornersOfItsBoxDoNotCount() {
        List<Entity> nearby = new ArrayList<>();
        List<Double> asked = new ArrayList<>();
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (proxy, method, args) -> {
                if (!method.getName().equals("getNearbyEntities")) {
                    throw new UnsupportedOperationException(method.getName());
                }
                asked.add((Double) args[1]);
                @SuppressWarnings("unchecked")
                Predicate<Entity> filter = (Predicate<Entity>) args[4];
                return nearby.stream().filter(filter).toList();
            });
        nearby.add(at(new Location(world, 10, 0, 0)));
        nearby.add(at(new Location(world, 20, 0, 20))); // dentro de la caja, fuera del radio

        assertEquals(1, MythicMobs.countAround(new Location(world, 0, 0, 0), 24.0, entity -> true));
        assertEquals(List.of(24.0), asked);
    }

    private static Entity at(Location location) {
        return (Entity) Proxy.newProxyInstance(Entity.class.getClassLoader(), new Class<?>[] {Entity.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getLocation" -> location;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}

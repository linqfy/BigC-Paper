package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MythicMobsSweepTest {

    @Test
    void aSummonDuringThePassDoesNotBreakItAndWaitsForTheNextOne() {
        Map<String, String> tracked = new LinkedHashMap<>();
        tracked.put("hel", "hel");
        tracked.put("dead", "dead");
        tracked.put("victim", "victim");
        tracked.put("draugr", "draugr");
        List<String> visited = new ArrayList<>();

        MythicMobs.sweep(tracked, mob -> !mob.equals("dead"), mob -> {
            visited.add(mob);
            if (mob.equals("hel")) {
                tracked.put("spawn", "spawn"); // Hel invoca una cria
                tracked.remove("victim"); // y otro mob muere en plena pasada
            }
        });

        assertEquals(List.of("hel", "draugr"), visited);
        assertEquals(List.of("hel", "draugr", "spawn"), List.copyOf(tracked.keySet()));

        visited.clear();
        MythicMobs.sweep(tracked, mob -> true, visited::add);
        assertEquals(List.of("hel", "draugr", "spawn"), visited);
    }
}

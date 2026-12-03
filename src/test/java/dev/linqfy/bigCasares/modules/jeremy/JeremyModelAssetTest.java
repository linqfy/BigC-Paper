package dev.linqfy.bigCasares.modules.jeremy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The robot asset must contain every animation the runtime asks BetterModel
 * for: a missing name only shows up in game as a frozen model.
 */
class JeremyModelAssetTest {
    private static final Path MODEL = Path.of("src/main/resources/bettermodel/models/bigcasares_jeremy.bbmodel");

    @Test
    void everyAnimationPlayedByTheRuntimeExistsInTheModel() throws Exception {
        JsonObject model = read();
        Set<String> names = new HashSet<>();
        for (JsonElement animation : model.getAsJsonArray("animations")) {
            names.add(animation.getAsJsonObject().get("name").getAsString());
        }
        for (JeremyAnimation animation : JeremyAnimation.values()) {
            assertTrue(names.contains(animation.key()), "missing animation " + animation.key());
        }
    }

    @Test
    void animationsOnlyDriveBonesThatExist() throws Exception {
        JsonObject model = read();
        Set<String> bones = new HashSet<>();
        for (JsonElement group : model.getAsJsonArray("groups")) {
            bones.add(group.getAsJsonObject().get("uuid").getAsString());
        }
        assertEquals(5, bones.size(), "chassis, front sensor, lights and two wheels keep the display-entity count low");
        for (JsonElement animation : model.getAsJsonArray("animations")) {
            for (String bone : animation.getAsJsonObject().getAsJsonObject("animators").keySet()) {
                assertTrue(bones.contains(bone), "animation " + animation.getAsJsonObject().get("name") + " drives a missing bone");
            }
        }
    }

    @Test
    void theLightsGlowFromTheirOwnBoneInsideTheChassis() throws Exception {
        JsonObject model = read();
        java.util.Map<String, JsonObject> groups = new java.util.HashMap<>();
        for (JsonElement group : model.getAsJsonArray("groups")) {
            groups.put(group.getAsJsonObject().get("name").getAsString(), group.getAsJsonObject());
        }
        // The plugin brightens these bones by name: a renamed bone would only show up in game as dark lights.
        for (String bone : JeremyModelSettings.GLOW_BONES) {
            assertTrue(groups.containsKey(bone), "missing glow bone " + bone);
        }
        JsonObject lights = groups.get("luces");
        assertEquals(groups.get("robot_chasis").get("origin"), lights.get("origin"),
            "the lights pivot with the chassis, so its animations carry them");
        Set<String> names = new HashSet<>();
        java.util.Map<String, String> byUuid = new java.util.HashMap<>();
        for (JsonElement element : model.getAsJsonArray("elements")) {
            byUuid.put(element.getAsJsonObject().get("uuid").getAsString(), element.getAsJsonObject().get("name").getAsString());
        }
        for (JsonElement node : model.getAsJsonArray("outliner")) {
            collectLights(node.getAsJsonObject(), lights.get("uuid").getAsString(), byUuid, names, false);
        }
        assertEquals(Set.of("faro_blanco_der", "faro_blanco_izq", "faro_rojo_der", "faro_rojo_izq",
            "reflector_frontal_der", "reflector_frontal_izq", "reflector_lateral_der", "reflector_lateral_izq"), names);
        boolean nested = false;
        for (JsonElement node : model.getAsJsonArray("outliner")) {
            JsonObject top = node.getAsJsonObject();
            if (top.get("uuid").getAsString().equals(groups.get("robot_chasis").get("uuid").getAsString())) {
                for (JsonElement child : top.getAsJsonArray("children")) {
                    nested |= child.isJsonObject() && child.getAsJsonObject().get("uuid").getAsString()
                        .equals(lights.get("uuid").getAsString());
                }
            }
        }
        assertTrue(nested, "the lights bone hangs under robot_chasis in the outliner");
    }

    @Test
    void jeremyFitsInOneBlockOneWideAndOneHigh() throws Exception {
        JsonObject model = read();
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (JsonElement element : model.getAsJsonArray("elements")) {
            JsonObject cube = element.getAsJsonObject();
            for (String corner : new String[] {"from", "to"}) {
                var point = cube.getAsJsonArray(corner);
                minX = Math.min(minX, point.get(0).getAsDouble());
                maxX = Math.max(maxX, point.get(0).getAsDouble());
                maxY = Math.max(maxY, point.get(1).getAsDouble());
                minZ = Math.min(minZ, point.get(2).getAsDouble());
                maxZ = Math.max(maxZ, point.get(2).getAsDouble());
            }
        }
        var config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
            Path.of("src/main/resources/config.yml").toFile());
        for (double scale : new double[] {JeremyModelSettings.defaults().scale(), config.getDouble("jeremy.model.scale")}) {
            double blocks = scale / 16.0;
            assertTrue((maxX - minX) * blocks <= 1.0, "robot wider than a block at scale " + scale);
            assertTrue((maxZ - minZ) * blocks <= 1.0, "robot longer than a block at scale " + scale);
            assertTrue(maxY * blocks <= 1.0, "robot taller than a block at scale " + scale);
        }
        // The vanilla spider's hitbox is 1.4 x 0.9: shrunk, it must go through a one-block gap too.
        assertTrue(1.4 * JeremySpawner.BODY_SCALE < 1.0 && 0.9 * JeremySpawner.BODY_SCALE < 1.0);
    }

    @Test
    void everyGroupListsTheSameChildrenAsTheOutliner() throws Exception {
        // Blockbench 5 keeps each group's direct children twice (in "groups" and in the outliner); a model edited by a
        // tool must keep both in step, or Blockbench and BetterModel can read different trees.
        JsonObject model = read();
        java.util.Map<String, JsonObject> groups = new java.util.HashMap<>();
        for (JsonElement group : model.getAsJsonArray("groups")) {
            groups.put(group.getAsJsonObject().get("uuid").getAsString(), group.getAsJsonObject());
        }
        java.util.ArrayDeque<JsonObject> nodes = new java.util.ArrayDeque<>();
        for (JsonElement node : model.getAsJsonArray("outliner")) nodes.add(node.getAsJsonObject());
        int checked = 0;
        while (!nodes.isEmpty()) {
            JsonObject node = nodes.poll();
            java.util.List<String> children = new java.util.ArrayList<>();
            for (JsonElement child : node.getAsJsonArray("children")) {
                if (child.isJsonObject()) {
                    children.add(child.getAsJsonObject().get("uuid").getAsString());
                    nodes.add(child.getAsJsonObject());
                } else {
                    children.add(child.getAsString());
                }
            }
            JsonObject group = groups.get(node.get("uuid").getAsString());
            java.util.List<String> listed = new java.util.ArrayList<>();
            for (JsonElement child : group.getAsJsonArray("children")) listed.add(child.getAsString());
            assertEquals(children, listed, "children of " + group.get("name").getAsString());
            checked++;
        }
        assertEquals(groups.size(), checked, "every group sits in the outliner");
    }

    private static void collectLights(JsonObject node, String lightsUuid, java.util.Map<String, String> byUuid,
                                      Set<String> names, boolean inside) {
        boolean here = inside || node.get("uuid").getAsString().equals(lightsUuid);
        for (JsonElement child : node.getAsJsonArray("children")) {
            if (child.isJsonObject()) collectLights(child.getAsJsonObject(), lightsUuid, byUuid, names, here);
            else if (here) names.add(byUuid.get(child.getAsString()));
        }
    }

    @Test
    void modelIsCentredOnTheEntityWithItsTextureEmbedded() throws Exception {
        JsonObject model = read();
        assertEquals("bigcasares_jeremy", model.get("name").getAsString());
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (JsonElement element : model.getAsJsonArray("elements")) {
            JsonObject cube = element.getAsJsonObject();
            for (String corner : new String[] {"from", "to"}) {
                double x = cube.getAsJsonArray(corner).get(0).getAsDouble();
                double z = cube.getAsJsonArray(corner).get(2).getAsDouble();
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
        }
        assertEquals(0.0, (minX + maxX) / 2.0, 0.5, "robot must sit centred on the spider");
        assertEquals(0.0, (minZ + maxZ) / 2.0, 0.5, "robot must sit centred on the spider");

        String source = model.getAsJsonArray("textures").get(0).getAsJsonObject().get("source").getAsString();
        assertTrue(source.startsWith("data:image/png;base64,"));
        byte[] png = Base64.getDecoder().decode(source.substring("data:image/png;base64,".length()));
        assertEquals((byte) 0x89, png[0]);
        assertEquals('P', png[1]);
    }

    private static JsonObject read() throws Exception {
        return JsonParser.parseString(Files.readString(MODEL)).getAsJsonObject();
    }
}

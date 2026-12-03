package dev.linqfy.bigCasares.modules.acidrain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Structural rules of the three Acid Rain models (an acid slime, a corroded
 * zombie and a spitter): parts the runtime animates, acid that can glow,
 * geometry Java item models can draw, and animations that do what their names
 * promise (the throat swells before the spit, the melt really collapses the body).
 */
class AcidMobVisualDesignTest {
    private static final Path MODELS = Path.of("src/main/resources/bettermodel/models");
    private static final Map<String, AcidRainMobType> TYPES = Map.of(
        "toxic_mob", AcidRainMobType.CRAWLER,
        "toxic_brute", AcidRainMobType.BRUTE,
        "toxic_spitter", AcidRainMobType.SPITTER);
    private static final Map<String, Integer> TEXTURE_SIZE = Map.of(
        "toxic_mob", 64, "toxic_brute", 64, "toxic_spitter", 64);
    private static final Map<String, String> BODY = Map.of(
        "toxic_mob", "Crawler", "toxic_brute", "Brute", "toxic_spitter", "Spitter");

    @Test
    void slimeIsAGooBlobWithAFaceACoreAndBubblesThatHops() throws Exception {
        JsonObject model = model("toxic_mob");
        assertTrue(boneNames(model).containsAll(Set.of("Body", "AcidGlow", "HeadGlow", "Bubbles")));
        assertTrue(boneNames(model).stream().noneMatch(bone -> bone.startsWith("Leg")), "a slime has no legs");
        Set<String> cubes = cubeNames(model);
        assertTrue(cubes.containsAll(Set.of("ShellBody", "SacCore", "EyeLeft", "EyeRight", "Mouth", "PuddleRing")));
        assertTrue(cubes.stream().filter(cube -> cube.startsWith("Bubble")).count() >= 4,
            "bubbles floating in the goo");
        // The hop lifts the whole slime and squashes and stretches the goo.
        JsonObject walk = animation(model, "walk");
        double peak = 0;
        for (double t = 0; t <= walk.get("length").getAsDouble(); t += 0.05) {
            peak = Math.max(peak, keyframe(walk, "Crawler", "position", t).y);
        }
        assertTrue(peak >= 2.0, "the slime must leave the ground when it hops");
        assertTrue(keyframe(walk, "Body", "scale", 0.0).y < 0.9, "it lands squashed");
    }

    @Test
    void zombieAndSpitterHaveTheirOwnTelltaleParts() throws Exception {
        assertTrue(cubeNames(model("toxic_brute")).containsAll(Set.of("HeadShell", "Jaw", "Pauldron", "Chest")),
            "the corroded zombie keeps a rusted pauldron on its shoulder");
        assertTrue(cubeNames(model("toxic_spitter")).containsAll(Set.of("HeadShell", "Snout", "SacShell", "SacCore")),
            "the spitter carries its acid sac under the snout");
    }

    @Test
    void humanoidsHaveArticulatedLimbsAndFaces() throws Exception {
        for (String name : Set.of("toxic_brute", "toxic_spitter")) {
            JsonObject model = model(name);
            assertTrue(boneNames(model).containsAll(Set.of(
                "Head", "Jaw", "ArmLeft", "ArmRight", "LegLeft", "LegRight")));
            assertArticulatedWalk(model, 4);
        }
        assertTrue(boneNames(model("toxic_spitter")).contains("Throat"), "the spitter needs its throat sac");
    }

    @Test
    void everyModelHasGlowingAcidAndHangingDrips() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject model = model(name);
            Set<String> glowBones = new HashSet<>(boneNames(model));
            glowBones.retainAll(AcidRainMobModels.GLOW_BONES);
            assertTrue(glowBones.size() >= 2, name + " needs glowing acid and glowing eyes");
            assertTrue(cubeNames(model).stream().filter(c -> c.contains("Drip")).count() >= 2,
                name + " needs hanging acid geometry, not just painted stains");
            assertFalse(cubeNames(model).stream().anyMatch(c -> c.contains("Tank") || c.contains("Valve")
                || c.contains("Shirt") || c.contains("Trousers") || c.contains("Bow")),
                "melted creatures carry no clothes, tanks or vanilla weapons");
        }
    }

    @Test
    void cubeRotationsAreSingleAxisJavaItemModelAngles() throws Exception {
        Set<Double> allowed = Set.of(-45.0, -22.5, 0.0, 22.5, 45.0);
        for (String name : TYPES.keySet()) {
            for (var element : model(name).getAsJsonArray("elements")) {
                JsonObject cube = element.getAsJsonObject();
                Vector3d rotation = vector(cube, "rotation");
                int axes = (rotation.x != 0 ? 1 : 0) + (rotation.y != 0 ? 1 : 0) + (rotation.z != 0 ? 1 : 0);
                assertTrue(axes <= 1, name + "/" + cube.get("name") + " rotates on more than one axis");
                assertTrue(allowed.contains(rotation.x) && allowed.contains(rotation.y) && allowed.contains(rotation.z),
                    name + "/" + cube.get("name") + " uses an angle Java item models cannot draw");
            }
        }
    }

    @Test
    void allUvsAndBoneReferencesAreValid() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject model = model(name);
            Set<String> ids = new HashSet<>();
            for (var element : model.getAsJsonArray("elements")) {
                JsonObject cube = element.getAsJsonObject();
                assertTrue(ids.add(cube.get("uuid").getAsString()));
                for (var face : cube.getAsJsonObject("faces").entrySet()) {
                    JsonObject data = face.getValue().getAsJsonObject();
                    assertEquals(0, data.get("texture").getAsInt());
                    for (var uv : data.getAsJsonArray("uv")) {
                        assertTrue(uv.getAsDouble() >= 0 && uv.getAsDouble() <= 256);
                    }
                }
            }
            for (var group : model.getAsJsonArray("groups")) {
                assertTrue(ids.add(group.getAsJsonObject().get("uuid").getAsString()));
            }
            Set<String> referenced = new HashSet<>();
            collectOutliner(model.getAsJsonArray("outliner"), ids, referenced);
            assertEquals(ids, referenced, "every cube/bone must be reachable exactly once");
            for (var animation : model.getAsJsonArray("animations")) {
                JsonObject a = animation.getAsJsonObject();
                for (var animator : a.getAsJsonObject("animators").entrySet()) {
                    assertTrue(ids.contains(animator.getKey()));
                    for (var frame : animator.getValue().getAsJsonObject().getAsJsonArray("keyframes")) {
                        double time = frame.getAsJsonObject().get("time").getAsDouble();
                        assertTrue(time >= 0 && time <= a.get("length").getAsDouble() + 1e-6);
                    }
                }
            }
        }
    }

    @Test
    void betterModelTextureMetadataIsCanonical() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject texture = model(name).getAsJsonArray("textures").get(0).getAsJsonObject();
            assertTrue(texture.has("frame_time"), "texture timing must not default to zero");
            assertEquals(1, texture.get("frame_time").getAsInt());
            assertFalse(texture.get("frame_interpolate").getAsBoolean());
            int size = TEXTURE_SIZE.get(name); // one texel per model pixel, pixel-art textures
            assertEquals(size, texture.get("uv_width").getAsInt());
            assertEquals(size, texture.get("uv_height").getAsInt());
        }
    }

    @Test
    void throatSwellsBeforeTheSpitAndDeflatesAfter() throws Exception {
        JsonObject spit = animation(model("toxic_spitter"), "spit");
        double length = spit.get("length").getAsDouble();
        assertTrue(keyframe(spit, "Throat", "scale", length * 0.55).x > 1.3, "the pump must be visible");
        assertEquals(1.0, keyframe(spit, "Throat", "scale", length).x, 0.01);
    }

    @Test
    void meltCollapsesEveryBodyIntoAPuddle() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject melt = animation(model(name), "melt");
            Vector3d end = keyframe(melt, BODY.get(name), "scale", melt.get("length").getAsDouble());
            assertTrue(end.y <= 0.2, name + " must end flattened");
            assertTrue(end.x >= 1.2, name + " must spread out as it melts");
        }
    }

    @Test
    void spawnRisesFromBelowTheGround() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject spawn = animation(model(name), "spawn");
            assertTrue(keyframe(spawn, BODY.get(name), "position", 0.0).y < -8.0, name + " must start underground");
            assertEquals(0.0, keyframe(spawn, BODY.get(name), "position", spawn.get("length").getAsDouble()).y, 0.01);
        }
    }

    @Test
    void everyVisibleCubeHasSixTexturedFacesAndPositiveVolume() throws Exception {
        for (String name : TYPES.keySet()) {
            for (var element : model(name).getAsJsonArray("elements")) {
                JsonObject c = element.getAsJsonObject();
                assertEquals(Set.of("north", "south", "east", "west", "up", "down"),
                    c.getAsJsonObject("faces").keySet());
                Vector3d size = vector(c, "to").sub(vector(c, "from"));
                assertTrue(size.x > 0 && size.y > 0 && size.z > 0);
                for (var face : c.getAsJsonObject("faces").entrySet()) {
                    var uv = face.getValue().getAsJsonObject().getAsJsonArray("uv");
                    assertTrue(uv.get(2).getAsDouble() > uv.get(0).getAsDouble());
                    assertTrue(uv.get(3).getAsDouble() > uv.get(1).getAsDouble());
                }
            }
        }
    }

    @Test
    void creatureMeshesStayInsideTheirVisualBudget() throws Exception {
        for (String name : TYPES.keySet()) {
            JsonObject model = model(name);
            assertTrue(model.getAsJsonArray("elements").size() <= 128);
            // Every bone with cubes is one display entity per mob.
            assertTrue(model.getAsJsonArray("groups").size() <= 16);
        }
    }

    private static JsonObject animation(JsonObject model, String name) {
        for (var animation : model.getAsJsonArray("animations")) {
            if (animation.getAsJsonObject().get("name").getAsString().equals(name)) {
                return animation.getAsJsonObject();
            }
        }
        throw new AssertionError("missing animation " + name);
    }

    private static Vector3d keyframe(JsonObject animation, String bone, String channel, double time) {
        JsonObject closest = null;
        double best = Double.MAX_VALUE;
        for (var value : animation.getAsJsonObject("animators").entrySet()) {
            JsonObject animator = value.getValue().getAsJsonObject();
            if (!animator.get("name").getAsString().equals(bone)) continue;
            for (var frame : animator.getAsJsonArray("keyframes")) {
                JsonObject f = frame.getAsJsonObject();
                double distance = Math.abs(f.get("time").getAsDouble() - time);
                if (f.get("channel").getAsString().equals(channel) && distance < best) {
                    best = distance;
                    closest = f;
                }
            }
        }
        assertNotNull(closest, "missing " + channel + " keyframes for " + bone);
        JsonObject point = closest.getAsJsonArray("data_points").get(0).getAsJsonObject();
        return new Vector3d(point.get("x").getAsDouble(), point.get("y").getAsDouble(), point.get("z").getAsDouble());
    }

    private static Vector3d vector(JsonObject object, String field) {
        if (!object.has(field)) {
            return new Vector3d();
        }
        var a = object.getAsJsonArray(field);
        return new Vector3d(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    private static Set<String> cubeNames(JsonObject model) {
        Set<String> names = new HashSet<>();
        for (var cube : model.getAsJsonArray("elements")) names.add(cube.getAsJsonObject().get("name").getAsString());
        return names;
    }

    private static void collectOutliner(com.google.gson.JsonArray nodes, Set<String> ids, Set<String> visited) {
        for (var node : nodes) {
            String id = node.isJsonPrimitive() ? node.getAsString() : node.getAsJsonObject().get("uuid").getAsString();
            assertTrue(ids.contains(id));
            assertTrue(visited.add(id), "duplicate outliner node: " + id);
            if (node.isJsonObject()) collectOutliner(node.getAsJsonObject().getAsJsonArray("children"), ids, visited);
        }
    }

    private static void assertArticulatedWalk(JsonObject model, int limbs) {
        assertTrue(animation(model, "walk").getAsJsonObject("animators").size() >= limbs + 1);
    }

    private static Set<String> boneNames(JsonObject model) {
        Set<String> names = new HashSet<>();
        for (var group : model.getAsJsonArray("groups")) names.add(group.getAsJsonObject().get("name").getAsString());
        return names;
    }

    private static JsonObject model(String name) throws Exception {
        return JsonParser.parseString(Files.readString(MODELS.resolve(name + ".bbmodel"))).getAsJsonObject();
    }
}

package dev.linqfy.bigCasares.modules.acidrain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Acid Rain mobs are the vanilla spider, zombie and skeleton (same proportions, axis-aligned boxes, heads that do
 * not open) damaged by the rain. The humanoids carry an inflated second layer of acid like the vanilla mobs' outer
 * layers; the spider's acid is painted on its body, so no drop stands off it.
 */
class AcidMobVisualDesignTest {
    private static final Path MODELS = Path.of("src/main/resources/bettermodel/models");
    private static final Set<String> ALL = Set.of("toxic_mob", "toxic_brute", "toxic_spitter");

    @Test
    void crawlerHasEightIndependentlyAnimatedLegsAndOneSnapped() throws Exception {
        JsonObject model = model("toxic_mob");
        Set<String> names = boneNames(model);
        for (int leg = 1; leg <= 4; leg++) {
            assertTrue(names.contains("Leg" + leg + "Left"));
            assertTrue(names.contains("Leg" + leg + "Right"));
        }
        assertArticulatedWalk(model, 8);
        assertTrue(length(cube(model, "Leg3Right")) < length(cube(model, "Leg1Right")), "one leg was snapped by the acid");
        assertTrue(cubeNames(model).containsAll(Set.of("Head", "Neck", "Abdomen", "AcidSac")));
    }

    @Test
    void humanoidsHaveVanillaLimbsAndHeadsThatDoNotOpen() throws Exception {
        for (String name : Set.of("toxic_brute", "toxic_spitter")) {
            JsonObject model = model(name);
            assertTrue(boneNames(model).containsAll(Set.of("Head", "ArmLeft", "ArmRight", "LegLeft", "LegRight")));
            assertFalse(boneNames(model).contains("Jaw"), name + " must not open its mouth");
            assertArticulatedWalk(model, 4);
        }
    }

    @Test
    void rainDamageIsPartOfTheGeometry() throws Exception {
        Set<String> zombie = cubeNames(model("toxic_brute"));
        assertTrue(zombie.containsAll(Set.of("Brain", "SkullLeft", "SkullBack")), "the zombie's head is broken open");
        Set<String> skeleton = cubeNames(model("toxic_spitter"));
        assertTrue(skeleton.contains("ArmLeftStump"));
        assertFalse(skeleton.contains("ArmLeft"), "the skeleton lost its left arm");
    }

    @Test
    void humanoidsCarryAnInflatedAcidLayerAndTheSpiderNone() throws Exception {
        assertTrue(inflatedAcidLayers(model("toxic_brute")) >= 3);
        assertTrue(inflatedAcidLayers(model("toxic_spitter")) >= 3);
        assertEquals(0, inflatedAcidLayers(model("toxic_mob")), "the spider's acid is painted on: nothing floats");
    }

    @Test
    void cubesStayAxisAlignedLikeVanillaMobs() throws Exception {
        for (String name : ALL) {
            for (var element : model(name).getAsJsonArray("elements")) {
                JsonObject c = element.getAsJsonObject();
                if (c.has("rotation")) {
                    assertEquals(0.0, vector(c, "rotation").length(), 1e-9, c.get("name").getAsString() + " is rotated");
                }
            }
        }
    }

    @Test
    void bowStringSpansBetweenTheLimbTips() throws Exception {
        JsonObject m = model("toxic_spitter");
        JsonObject string = cube(m, "BowString");
        assertEquals(vector(cube(m, "BowLowerTip"), "to").y, vector(string, "from").y, 0.3);
        assertEquals(vector(cube(m, "BowUpperTip"), "from").y, vector(string, "to").y, 0.3);
    }

    @Test
    void allUvsAndBoneReferencesAreValid() throws Exception {
        for (String name : Set.of("toxic_mob", "toxic_brute", "toxic_spitter")) {
            JsonObject model = model(name);
            Set<String> ids = new HashSet<>();
            for (var element : model.getAsJsonArray("elements")) {
                JsonObject cube = element.getAsJsonObject();
                assertTrue(ids.add(cube.get("uuid").getAsString()));
                for (var face : cube.getAsJsonObject("faces").entrySet()) {
                    JsonObject data = face.getValue().getAsJsonObject();
                    assertEquals(0, data.get("texture").getAsInt());
                    for (var uv : data.getAsJsonArray("uv")) {
                        assertTrue(uv.getAsDouble() >= 0 && uv.getAsDouble() <= 128);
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
                        assertTrue(time >= 0 && time <= a.get("length").getAsDouble());
                    }
                }
            }
        }
    }

    @Test
    void betterModelTextureMetadataIsCanonical() throws Exception {
        for (String name : Set.of("toxic_mob", "toxic_brute", "toxic_spitter")) {
            JsonObject texture = model(name).getAsJsonArray("textures").get(0).getAsJsonObject();
            assertTrue(texture.has("frame_time"), "texture timing must not default to zero");
            assertEquals(1, texture.get("frame_time").getAsInt());
            assertFalse(texture.get("frame_interpolate").getAsBoolean());
            assertEquals(128, texture.get("uv_width").getAsInt());
            assertEquals(128, texture.get("uv_height").getAsInt());
        }
    }

    @Test
    void bowStaysUprightWhileArmRaisesToAim() throws Exception {
        JsonObject m = model("toxic_spitter");
        for (var animation : m.getAsJsonArray("animations")) {
            JsonObject a = animation.getAsJsonObject();
            if (!a.get("name").getAsString().equals("attack")) continue;
            for (double time : new double[]{0.2, 0.4}) {
                Quaterniond arm = keyframeRotation(a, "ArmRight", time);
                Quaterniond bow = keyframeRotation(a, "AcidBow", time);
                Vector3d up = new Vector3d(0, 1, 0).rotate(arm.mul(bow));
                assertTrue(up.y > 0.99, "bow must not turn sideways when aiming");
            }
            return;
        }
        fail("missing attack animation");
    }

    private static Quaterniond keyframeRotation(JsonObject animation, String bone, double time) {
        for (var value : animation.getAsJsonObject("animators").entrySet()) {
            JsonObject animator = value.getValue().getAsJsonObject();
            if (!animator.get("name").getAsString().equals(bone)) continue;
            for (var frame : animator.getAsJsonArray("keyframes")) {
                JsonObject f = frame.getAsJsonObject();
                if (!f.get("channel").getAsString().equals("rotation")
                    || Math.abs(f.get("time").getAsDouble() - time) > 0.0001) continue;
                JsonObject r = f.getAsJsonArray("data_points").get(0).getAsJsonObject();
                return new Quaterniond().rotationZYX(Math.toRadians(r.get("z").getAsDouble()),
                    Math.toRadians(r.get("y").getAsDouble()), Math.toRadians(r.get("x").getAsDouble()));
            }
        }
        throw new AssertionError("missing rotation: " + bone + " at " + time);
    }

    private static long inflatedAcidLayers(JsonObject model) {
        long layers = 0;
        for (var element : model.getAsJsonArray("elements")) {
            JsonObject c = element.getAsJsonObject();
            double from = c.getAsJsonArray("from").get(1).getAsDouble();
            if (c.get("name").getAsString().contains("Acid") && from != Math.rint(from)) {
                layers++;
            }
        }
        return layers;
    }

    private static double length(JsonObject cube) {
        return vector(cube, "to").sub(vector(cube, "from")).length();
    }

    @Test
    void everyVisibleCubeHasSixTexturedFacesAndPositiveVolume() throws Exception {
        for (String name : Set.of("toxic_mob", "toxic_brute", "toxic_spitter")) {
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

    private static JsonObject cube(JsonObject model, String name) {
        for (var e : model.getAsJsonArray("elements")) {
            if (e.getAsJsonObject().get("name").getAsString().equals(name)) return e.getAsJsonObject();
        }
        throw new AssertionError("Missing cube " + name);
    }

    private static Vector3d vector(JsonObject object, String field) {
        var a = object.getAsJsonArray(field);
        return new Vector3d(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    @Test
    void creatureMeshesStayInsideTheirVisualBudget() throws Exception {
        for (String name : Set.of("toxic_mob", "toxic_brute", "toxic_spitter")) {
            JsonObject model = model(name);
            assertTrue(model.getAsJsonArray("elements").size() <= 128);
            assertTrue(model.getAsJsonArray("groups").size() <= 16);
        }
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
        for (var animation : model.getAsJsonArray("animations")) {
            JsonObject a = animation.getAsJsonObject();
            if (a.get("name").getAsString().equals("walk")) {
                assertTrue(a.getAsJsonObject("animators").size() >= limbs, "every limb moves when walking");
                return;
            }
        }
        fail("missing walk animation");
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

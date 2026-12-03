package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The primed bomb's model plays the same shake and swell as the block display fallback (NuclearBombPose). */
class NuclearBombModelTest {
    @Test
    void thePrimedAnimationLastsTheFuseAndSwellsLikeThePose() throws IOException {
        JsonObject model;
        try (InputStream stream = getClass().getClassLoader()
            .getResourceAsStream("bettermodel/models/" + ToxicNuclearBomb.MODEL + ".bbmodel")) {
            assertNotNull(stream);
            model = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
        JsonObject animation = null;
        for (JsonElement element : model.getAsJsonArray("animations")) {
            if (ToxicNuclearBomb.PRIMED_ANIMATION.equals(element.getAsJsonObject().get("name").getAsString())) {
                animation = element.getAsJsonObject();
            }
        }
        assertNotNull(animation);
        assertEquals(ToxicNuclearBomb.FUSE_TICKS / 20.0, animation.get("length").getAsDouble(), 1e-9);
        JsonObject root = animation.getAsJsonObject("animators").asMap().values().iterator().next().getAsJsonObject();
        JsonArray keyframes = root.getAsJsonArray("keyframes");
        for (int tick : new int[] {0, 140, 280}) {
            float p = NuclearBombPose.progress(tick);
            JsonObject scale = keyframe(keyframes, "scale", tick / 20.0);
            assertEquals(NuclearBombPose.swell(p) - p * 0.3F, scale.get("y").getAsFloat(), 1e-3, "height at " + tick);
            JsonObject rotation = keyframe(keyframes, "rotation", tick / 20.0);
            assertEquals(NuclearBombPose.shakeDegrees(tick, p), rotation.get("y").getAsFloat(), 1e-3, "shake at " + tick);
        }
    }

    private static JsonObject keyframe(JsonArray keyframes, String channel, double time) {
        for (JsonElement element : keyframes) {
            JsonObject keyframe = element.getAsJsonObject();
            if (channel.equals(keyframe.get("channel").getAsString())
                && Math.abs(keyframe.get("time").getAsDouble() - time) < 1e-6) {
                return keyframe.getAsJsonArray("data_points").get(0).getAsJsonObject();
            }
        }
        throw new AssertionError("no " + channel + " keyframe at " + time);
    }
}

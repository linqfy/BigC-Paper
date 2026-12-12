package dev.linqfy.bigCasares.combat;

import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.Test;
import sun.reflect.ReflectionFactory;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class HarmProbeEventTest {
    private static final String MODULES = "dev.linqfy.bigCasares.modules.";

    /**
     * Listeners that count, spend, reward or change something, so a question must not reach their logic.
     * Left out because the tests cannot load their classes (they need Paper types): {@code DonPollosBossMinions},
     * {@code PaperAbyssGuardianRuntime}, {@code SiftCreatures} and {@code SiftSifters}.
     */
    private static final List<String> IGNORE_QUESTIONS = List.of(
        "acidrain.AcidRainMobListener#onDamage",
        "alexscaves.abyssal.DeepOneItems#onHurt",
        "alexscaves.core.mob.ModMobListener#onAttack",
        "alexscaves.forlorn.DesolateDagger#onHit",
        "alexscaves.forlorn.TotemOfPossession#onHit",
        "alexscaves.integration.BossIntegrationListener#stashHealth",
        "alexscaves.integration.BossIntegrationListener#onDamage",
        "alexscaves.primordial.PrimordialTaming#onClub",
        "alexscaves.primordial.PrimordialTaming#onOwnerFight",
        "humillacion.HumillacionListener#onDamage",
        "jeremy.JeremyListener#onDamageApplied",
        "missions.MissionListener#onDamage",
        "mobscaling.MobScalingMutations#onEntityDamageByEntity",
        "mobscaling.MobScalingMutations#onEntityDamage",
        "moderation.ModerationListener#onDamage",
        "moderation.anticheat.AnticheatListener#onDamage",
        "mutango.MutangoCombat#onDamageDealt",
        "mutango.MutangoCombat#onThorns",
        "quadrants.QuadrantListener#onPvpApplied",
        "schizophrenia.SchizophreniaListener#onLobotomy",
        "sift.SiftEchoGolems#onDamageStart",
        "sift.SiftEchoGolems#onDamage",
        "sift.SiftSingers#onDamage",
        "specialitems.TrackerCompassListener#onPlayerHit",
        "trimabilities.TrimAbilityListener#onDamage");

    /**
     * Each listener is made without running a constructor, so every collaborator is null: a handler that goes past the
     * question touches one of them (or the question's missing entities) and throws.
     */
    @Test
    void theListenersThatActOnAHitIgnoreAQuestion() throws Exception {
        HarmProbeEvent question = (HarmProbeEvent) hollow(HarmProbeEvent.class);
        List<String> reacted = new ArrayList<>();
        for (String entry : IGNORE_QUESTIONS) {
            String[] parts = entry.split("#");
            Class<?> listener = Class.forName(MODULES + parts[0], false, getClass().getClassLoader());
            try {
                MethodHandle handler = handler(listener, parts[1]);
                handler.invoke(hollow(listener), question);
            } catch (Throwable failure) {
                reacted.add(entry + " -> " + failure);
            }
        }
        assertEquals(List.of(), reacted);
    }

    /** A bare damage event raised as a question would count as a real hit everywhere. */
    @Test
    void questionsAreAlwaysMarked() throws IOException {
        List<String> bare;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            bare = files.filter(path -> path.toString().endsWith(".java")).filter(path -> {
                try {
                    String source = Files.readString(path);
                    return source.contains("new EntityDamageByEntityEvent(") || source.contains("new EntityDamageEvent(");
                } catch (IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }).map(Path::toString).toList();
        }
        assertFalse(!bare.isEmpty(), () -> "Usar HarmProbeEvent en: " + bare);
    }

    /** A method handle resolves one signature; reflection would load every Paper type the class mentions. */
    private static MethodHandle handler(Class<?> listener, String name) throws IllegalAccessException {
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(listener, MethodHandles.lookup());
        for (Class<?> event : List.of(EntityDamageByEntityEvent.class, EntityDamageEvent.class)) {
            try {
                return lookup.findVirtual(listener, name, MethodType.methodType(void.class, event));
            } catch (NoSuchMethodException | IllegalAccessException other) {
                // the other signature
            }
        }
        throw new AssertionError("No existe " + listener.getName() + "#" + name);
    }

    private static Object hollow(Class<?> type) throws Exception {
        Constructor<?> constructor = ReflectionFactory.getReflectionFactory()
            .newConstructorForSerialization(type, Object.class.getDeclaredConstructor());
        return constructor.newInstance();
    }
}

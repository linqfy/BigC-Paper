package dev.linqfy.bigCasares.modules.tideframe;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures how often the click box follows a player with a panel open, replaying the move events of real movement
 * (walking and sprinting speeds, the vanilla jump arc) through the same rule {@link NativeMenus#move} uses.
 */
class NativeMenusCatcherTest {
    private static final double EYES = 1.62;
    private static final double WALK = 4.317 / 20, SPRINT_JUMP = 0.5;

    @Test
    void walkingMovesTheBoxAboutEveryFifthEventInsteadOfEveryOne() {
        Walk walk = new Walk();
        for (int tick = 0; tick < 100; tick++) walk.step(WALK, 0);
        // Before: 100 teleports in these 5 seconds, one per move event.
        assertTrue(walk.moves <= 25, "teleports in 5 s of walking: " + walk.moves);
        assertTrue(walk.moves >= 15, "the box still keeps up: " + walk.moves);
    }

    @Test
    void jumpingInPlaceMovesTheBoxOnceAndNoMore() {
        Walk walk = new Walk();
        for (int jump = 0; jump < 5; jump++) walk.jump(0);
        assertEquals(1, walk.moves);
    }

    @Test
    void sprintJumpingNeverLeavesTheEyesOutsideTheBox() {
        Walk walk = new Walk();
        for (int jump = 0; jump < 10; jump++) walk.jump(SPRINT_JUMP);
        // 40 of 120 events at the time of writing; before, all 120.
        assertTrue(walk.moves <= walk.events / 2, "teleports over 10 sprint jumps: " + walk.moves + " of " + walk.events);
    }

    @Test
    void aBoxInAnotherWorldNeverHolds() {
        var feet = new Location(null, 0, 64, 0);
        World other = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "other";
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var elsewhere = new Location(other, 0, 63, 0);
        assertTrue(NativeMenus.catcherHolds(NativeMenus.catcherAt(feet), feet, EYES));
        assertTrue(!NativeMenus.catcherHolds(elsewhere, feet, EYES));
    }

    /** Replays move events and applies the box rule, checking after each one that the eyes are inside the box. */
    private static final class Walk {
        Location feet = new Location(null, 0.5, 64, 0.5);
        Location box = NativeMenus.catcherAt(feet);
        int moves, events;

        void step(double dx, double dy) {
            feet = feet.clone().add(dx, dy, 0);
            events++;
            if (!NativeMenus.catcherHolds(box, feet, EYES)) {
                box = NativeMenus.catcherAt(feet);
                moves++;
            }
            double half = NativeMenus.CATCHER_WIDTH / 2.0, eyes = feet.getY() + EYES - box.getY();
            assertTrue(Math.abs(feet.getX() - box.getX()) <= half && eyes >= 0 && eyes <= NativeMenus.CATCHER_HEIGHT,
                "eyes outside the box after event " + events);
        }

        /** The vanilla jump: 0.42 up, then gravity 0.08 and drag 0.98 per tick, until back on the ground. */
        void jump(double forward) {
            double ground = feet.getY(), velocity = 0.42;
            do {
                double next = Math.max(ground, feet.getY() + velocity);
                step(forward, next - feet.getY());
                velocity = (velocity - 0.08) * 0.98;
            } while (feet.getY() > ground);
        }
    }
}

package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.resourcepack.JavaPackDelivery;
import dev.linqfy.bigCasares.modules.resourcepack.ResourcePackGateway;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainWeatherTest {
    private final List<String> packets = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong(1_000_000);
    private final AcidRainWeather weather = new AcidRainWeather(new ResourcePackGateway() {
        @Override
        public void requestJavaPack(UUID player, UUID id, URI uri, byte[] hash, String prompt, boolean required) {
            assertFalse(required);
            assertEquals("", prompt);
            packets.add("push " + player + " " + id);
        }

        @Override
        public void removeJavaPack(UUID player, UUID id) {
            packets.add("pop " + player + " " + id);
        }
    }, clock::get);

    @Test
    void sendsOnlyChangesAndCancelsPendingDownloads() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID inactive = UUID.randomUUID();
        JavaPackDelivery initial = pack();
        JavaPackDelivery refreshed = pack();
        weather.update(first, Optional.of(initial));
        weather.update(first, Optional.of(initial));
        weather.update(inactive, Optional.empty());
        weather.update(second, Optional.of(initial));
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(first, Optional.empty());
        weather.update(first, Optional.empty());
        weather.update(second, Optional.of(refreshed));
        weather.forget(second); // Disconnect clears the client's server pack stack.
        weather.update(second, Optional.of(refreshed));
        weather.clear();
        weather.clear();
        assertEquals(List.of(
            "push " + first + " " + initial.id(), "push " + second + " " + initial.id(),
            "pop " + first + " " + initial.id(), "pop " + second + " " + initial.id(),
            "push " + second + " " + refreshed.id(), "push " + second + " " + refreshed.id(),
            "pop " + second + " " + refreshed.id()), packets);
    }

    @Test
    void takingTheLayerOffIsImmediateButPuttingItBackWaitsSoReloadsNeverPileUp() {
        UUID player = UUID.randomUUID();
        JavaPackDelivery layer = pack();
        weather.update(player, Optional.of(layer));
        // The storm ends (or the player leaves its world) a moment later: the fog comes off at once.
        clock.addAndGet(5_000);
        weather.update(player, Optional.empty());
        assertFalse(weather.anyRequested());
        // The next warning starts right away: the layer waits for the gap instead of reloading the client again.
        clock.addAndGet(5_000);
        weather.update(player, Optional.of(layer));
        assertFalse(weather.anyRequested());
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer));
        assertEquals(List.of("push " + player + " " + layer.id(), "pop " + player + " " + layer.id(),
            "push " + player + " " + layer.id()), packets);
    }

    @Test
    void stoppingTheModuleTakesEveryLayerOffAtOnce() {
        UUID player = UUID.randomUUID();
        JavaPackDelivery layer = pack();
        weather.update(player, Optional.of(layer));
        weather.clear();
        assertEquals(List.of("push " + player + " " + layer.id(), "pop " + player + " " + layer.id()), packets);
    }

    @Test
    void aFailedDownloadIsAskedAgainTwiceAStormAndTheNextStormTriesAgain() {
        UUID player = UUID.randomUUID();
        JavaPackDelivery layer = pack();
        weather.update(player, Optional.of(layer));
        // Another pack's answer (the main pack) is not the layer's business.
        weather.answered(player, UUID.randomUUID(), AcidRainWeather.Answer.FAILED);
        assertTrue(weather.holds(player));
        weather.answered(player, layer.id(), AcidRainWeather.Answer.FAILED);
        assertFalse(weather.holds(player));
        weather.update(player, Optional.of(layer)); // too soon: waits for the gap
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer));
        weather.answered(player, layer.id(), AcidRainWeather.Answer.FAILED);
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer)); // two failures: no more this storm
        assertFalse(weather.holds(player));
        // Dropping out of the layer for a moment (the main pack sent again, another world) keeps the count.
        weather.update(player, Optional.empty());
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer));
        assertFalse(weather.holds(player));
        weather.stormOver(); // the storm ends
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer)); // the next one tries again
        assertEquals(List.of("push " + player + " " + layer.id(), "push " + player + " " + layer.id(),
            "push " + player + " " + layer.id()), packets);
    }

    @Test
    void aDeclinedLayerIsNotOfferedAgainUntilThePlayerRejoins() {
        UUID player = UUID.randomUUID();
        JavaPackDelivery layer = pack();
        weather.update(player, Optional.of(layer));
        weather.answered(player, layer.id(), AcidRainWeather.Answer.DECLINED);
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer));
        weather.stormOver();
        clock.addAndGet(AcidRainWeather.MIN_GAP_MILLIS);
        weather.update(player, Optional.of(layer)); // not even in the next storm
        assertFalse(weather.holds(player));
        weather.forget(player);
        weather.update(player, Optional.of(layer));
        assertEquals(List.of("push " + player + " " + layer.id(), "push " + player + " " + layer.id()), packets);
    }

    @Test
    void aLoadedOrDiscardedAnswerChangesNothing() {
        UUID player = UUID.randomUUID();
        JavaPackDelivery layer = pack();
        weather.update(player, Optional.of(layer));
        weather.answered(player, layer.id(), AcidRainWeather.Answer.LOADED);
        weather.answered(player, layer.id(), AcidRainWeather.Answer.OTHER);
        assertTrue(weather.holds(player));
        assertEquals(List.of("push " + player + " " + layer.id()), packets);
    }

    private static JavaPackDelivery pack() {
        return new JavaPackDelivery(UUID.randomUUID(), URI.create("https://example.test/weather.zip"),
            new byte[20], "acid-weather");
    }
}

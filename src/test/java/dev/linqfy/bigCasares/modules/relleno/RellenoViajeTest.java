package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.platform.ClientPlatform;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoViajeTest {

    /** Lo mínimo de un jugador: id, si sigue en el mundo, y qué títulos y efectos recibió. */
    private static final class FakePlayer {
        final UUID id = UUID.randomUUID();
        boolean valid = true;
        final List<Title> titles = new ArrayList<>();
        final List<Integer> effects = new ArrayList<>();
        int clears;
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[] {Player.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "isValid" -> valid;
                case "clearTitle" -> {
                    clears++;
                    yield null;
                }
                case "hashCode" -> id.hashCode();
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private final Map<UUID, Player> online = new HashMap<>();
    private final Map<UUID, ClientPlatform> platforms = new HashMap<>();
    private final Map<Player, FakePlayer> fakes = new HashMap<>();

    private RellenoViaje viaje(int seconds, boolean faces) {
        return new RellenoViaje(null, new RellenoViajeSettings(seconds, 3, 2, 1, faces),
            id -> platforms.getOrDefault(id, ClientPlatform.JAVA),
            (player, settings) -> fakes.get(player).effects.add(settings.ticks()),
            (player, title) -> fakes.get(player).titles.add(title));
    }

    private FakePlayer join() {
        FakePlayer fake = new FakePlayer();
        online.put(fake.id, fake.player);
        fakes.put(fake.player, fake);
        return fake;
    }

    private void run(RellenoViaje viaje, int ticks) {
        for (int i = 0; i < ticks; i++) {
            viaje.tick(online::get);
        }
    }

    @Test
    void effectsAndFacesEndAtTheSameTime() {
        RellenoViaje viaje = viaje(2, true);
        FakePlayer fake = join();
        viaje.start(fake.player);

        assertEquals(1, fake.effects.size());
        assertEquals(40, fake.effects.getFirst(), "los efectos duran lo mismo que las caras");
        run(viaje, 40);
        assertEquals(40 / RellenoCaras.TICKS_PER_FRAME - 1, fake.titles.size(), "una imagen cada 4 ticks");
        assertFalse(viaje.tripping(fake.id));
        run(viaje, 40);
        assertEquals(40 / RellenoCaras.TICKS_PER_FRAME - 1, fake.titles.size(), "terminado, no aparecen más");
        assertEquals(0, fake.clears, "nunca borra un título que podría ser de otro módulo");
    }

    @Test
    void bedrockOnlyGetsTheNausea() {
        RellenoViaje viaje = viaje(20, true);
        FakePlayer fake = join();
        platforms.put(fake.id, ClientPlatform.BEDROCK);
        viaje.start(fake.player);
        run(viaje, 100);
        assertEquals(1, fake.effects.size());
        assertTrue(fake.titles.isEmpty());
        assertFalse(viaje.tripping(fake.id));
    }

    @Test
    void leavingOrDyingEndsTheTrip() {
        RellenoViaje viaje = viaje(20, true);
        FakePlayer gone = join();
        FakePlayer dead = join();
        viaje.start(gone.player);
        viaje.start(dead.player);
        online.remove(gone.id);
        dead.valid = false;
        run(viaje, 8);
        assertFalse(viaje.tripping(gone.id));
        assertFalse(viaje.tripping(dead.id));
        assertTrue(dead.titles.isEmpty());
    }

    @Test
    void smokingAgainRestartsTheFaces() {
        RellenoViaje viaje = viaje(1, true);
        FakePlayer fake = join();
        viaje.start(fake.player);
        run(viaje, 15);
        viaje.start(fake.player);
        run(viaje, 15);
        assertTrue(viaje.tripping(fake.id));
        run(viaje, 10);
        assertFalse(viaje.tripping(fake.id));
    }

    @Test
    void zeroSecondsTurnsTheTripOff() {
        RellenoViaje viaje = viaje(0, true);
        FakePlayer fake = join();
        viaje.start(fake.player);
        run(viaje, 20);
        assertTrue(fake.effects.isEmpty());
        assertTrue(fake.titles.isEmpty());
    }

    @Test
    void clearingTheEffectsEndsTheFaces() {
        RellenoViaje viaje = viaje(20, true);
        FakePlayer fake = join();
        viaje.start(fake.player);
        run(viaje, 8);
        int shown = fake.titles.size();
        viaje.effectsCleared(fake.id);
        run(viaje, 40);
        assertFalse(viaje.tripping(fake.id));
        assertEquals(shown, fake.titles.size(), "sin efectos no aparecen más caras");
    }

    @Test
    void facesCanBeTurnedOffAndTheEffectsStay() {
        RellenoViaje viaje = viaje(2, false);
        FakePlayer fake = join();
        viaje.start(fake.player);
        run(viaje, 20);
        assertEquals(1, fake.effects.size());
        assertTrue(fake.titles.isEmpty());
        assertFalse(viaje.tripping(fake.id));
    }
}

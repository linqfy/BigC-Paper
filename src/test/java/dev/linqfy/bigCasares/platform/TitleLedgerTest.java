package dev.linqfy.bigCasares.platform;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The review case: weather drawn through the title must not cover, nor clear, a boss's or a scare's title. */
class TitleLedgerTest {
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private long now = 1_000_000L;
    private final TitleLedger ledger = new TitleLedger(() -> now);

    @Test
    void aModulesTitleKeepsTheWeatherOffTheScreenUntilItHasFaded() {
        ledger.hold(ANA, 4_000L);
        assertTrue(ledger.held(ANA));
        assertEquals(-1L, ledger.showPassive(ANA), "the rain must not draw over the boss's title");

        now += 3_999L;
        assertEquals(-1L, ledger.showPassive(ANA), "still fading out");
        now += 1L;
        assertFalse(ledger.held(ANA));
        assertTrue(ledger.showPassive(ANA) >= 0L, "the rain comes back once the title is gone");
    }

    @Test
    void theWeatherNeverClearsATitleShownAfterIt() {
        long rain = ledger.showPassive(ANA);
        ledger.hold(ANA, 2_000L);
        assertFalse(ledger.releasePassive(ANA, rain), "clearing the rain would erase the scare");

        now += 2_000L;
        assertFalse(ledger.releasePassive(ANA, rain), "and stays stale once the scare has faded");
    }

    @Test
    void theWeatherClearsOnlyItsLatestDrawingAndOnlyOnce() {
        long first = ledger.showPassive(ANA);
        long second = ledger.showPassive(ANA);
        assertFalse(ledger.releasePassive(ANA, first), "an older drawing is no longer on screen");
        assertTrue(ledger.releasePassive(ANA, second));
        assertFalse(ledger.releasePassive(ANA, second), "already cleared");
    }

    @Test
    void aClearFreesTheSlotAndInvalidatesTheWeathersToken() {
        long rain = ledger.showPassive(ANA);
        ledger.cleared(ANA);
        assertFalse(ledger.releasePassive(ANA, rain), "someone else already cleared the screen");

        ledger.hold(ANA, 10_000L);
        ledger.cleared(ANA);
        assertFalse(ledger.held(ANA), "a module that clears its own title gives the slot back at once");
        assertTrue(ledger.showPassive(ANA) >= 0L);
    }

    @Test
    void playersWhoLeftWhileHoldingAreSweptOnceTheirTitlesFaded() {
        for (int index = 0; index < 300; index++) {
            ledger.hold(new UUID(0L, index), 1_000L);
        }
        now += 1_000L;
        ledger.hold(ANA, 1_000L);
        assertEquals(1, ledger.size());
    }

    @Test
    void aLegacyTitleHoldsTheSlotForItsTicksWithTheGamesDefaults() {
        List<String> sent = new ArrayList<>();
        UUID id = UUID.randomUUID();
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "sendTitle" -> {
                    sent.add(args[0] + "|" + args[1] + "|" + args[2] + "," + args[3] + "," + args[4]);
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });

        TitleSlot.send(player, "§6§lVENGANZA", "§7contra Beto", 5, 50, 15);
        assertEquals(List.of("§6§lVENGANZA|§7contra Beto|5,50,15"), sent);
        assertTrue(TitleSlot.held(player));

        // A negative time is sent as the default, never passed on: the game would keep the previous title's 400 ticks.
        TitleSlot.send(player, "a", "b", 0, 400, 0);
        TitleSlot.send(player, "c", "d", -1, -1, -1);
        assertEquals("c|d|10,70,20", sent.getLast());

        TitleSlot.send(player, "", "", 0, 0, 0);
        assertFalse(TitleSlot.held(player), "a title with no time on screen holds nothing");
        TitleSlot.forget(id);
    }

    @Test
    void aTitleWithoutTimesIsSentWithTheDefaults() {
        // Sent without times, the game would keep the previous title's, which the slot could not know.
        Title bare = Title.title(Component.text("a"), Component.text("b"), null);
        assertEquals(Title.DEFAULT_TIMES, TitleSlot.withTimes(bare).times());
        assertEquals(Component.text("b"), TitleSlot.withTimes(bare).subtitle());
        Title timed = Title.title(Component.text("a"), Component.empty(),
            Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofSeconds(9), java.time.Duration.ZERO));
        assertSame(timed, TitleSlot.withTimes(timed));
    }
}

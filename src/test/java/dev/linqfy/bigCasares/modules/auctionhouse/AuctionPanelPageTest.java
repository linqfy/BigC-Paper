package dev.linqfy.bigCasares.modules.auctionhouse;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuctionPanelPageTest {
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static AuctionListing<String> listing(long id, String item, long price, int ageMinutes, int leftMinutes) {
        return new AuctionListing<>(id, SELLER, id % 2 == 0 ? "Martina" : "Tomás", item, price,
            NOW.minus(Duration.ofMinutes(ageMinutes)), NOW.plus(Duration.ofMinutes(leftMinutes)));
    }

    @Test
    void pagesHoldSixteenAndARequestBeyondTheEndShowsTheLastPage() {
        List<AuctionListing<String>> listings = new ArrayList<>();
        for (int i = 0; i < 35; i++) listings.add(listing(i, "item " + i, 10 + i, i, 60));
        var first = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "", 0, Function.identity());
        assertEquals(3, first.count());
        assertEquals(16, first.rows().size());
        var last = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "", 99, Function.identity());
        assertEquals(2, last.number());
        assertEquals(3, last.rows().size());
        var none = AuctionPanelPage.of(List.of(), 5);
        assertEquals(0, none.number());
        assertEquals(1, none.count());
        assertTrue(none.rows().isEmpty());
    }

    @Test
    void eachOrderSortsByItsKeyAndBreaksTiesNewestFirst() {
        var old = listing(1, "a", 300, 50, 10);
        var cheapNew = listing(2, "b", 100, 5, 90);
        var cheapOld = listing(3, "c", 100, 30, 40);
        var all = List.of(old, cheapNew, cheapOld);
        assertEquals(List.of(cheapNew, cheapOld, old), rows(all, AuctionPanelPage.Sort.NEWEST));
        assertEquals(List.of(cheapNew, cheapOld, old), rows(all, AuctionPanelPage.Sort.CHEAPEST));
        assertEquals(List.of(old, cheapOld, cheapNew), rows(all, AuctionPanelPage.Sort.ENDING));
        assertEquals(AuctionPanelPage.Sort.NEWEST, AuctionPanelPage.Sort.ENDING.next());
    }

    @Test
    void searchIgnoresAccentsAndCaseAndListsNamesThatStartWithItFirst() {
        var sword = listing(1, "Espada mágica", 100, 1, 60);
        var magic = listing(2, "Mágica espada", 100, 2, 60);
        var stone = listing(3, "Piedra", 100, 3, 60);
        var all = List.of(sword, magic, stone);
        var found = AuctionPanelPage.browse(all, AuctionPanelPage.Sort.NEWEST, "  MAGICA ", 0, Function.identity());
        assertEquals(List.of(magic, sword), found.rows());
        // The seller's name matches too ("Tomás" sells the odd ids).
        var bySeller = AuctionPanelPage.browse(all, AuctionPanelPage.Sort.NEWEST, "tomas", 0, Function.identity());
        assertEquals(List.of(sword, stone), bySeller.rows());
    }

    @Test
    void aListingThatWasSoldOrReplacedIsNotBoughtFromAStalePage() {
        Bank bank = new Bank();
        bank.balances.put(BUYER, 10_000L);
        var service = new AuctionHouseService<>(new AuctionHouseSettings(5, 1, 1_000_000, 0, Duration.ofHours(4)), bank,
            new Store(), Clock.fixed(NOW, ZoneOffset.UTC));
        service.list(SELLER, "Martina", "diamond", 500);
        AuctionListing<String> shown = service.active().getFirst();
        assertEquals(shown, AuctionPanelPage.resolve(service, shown).orElseThrow());

        var changed = new AuctionListing<>(shown.id(), shown.seller(), shown.sellerName(), shown.item(), 400,
            shown.createdAt(), shown.expiresAt());
        assertTrue(AuctionPanelPage.resolve(service, changed).isEmpty(), "a different price is not the shown listing");

        assertEquals(AuctionHouseService.BuyStatus.BOUGHT, service.buy(BUYER, shown.id()).status());
        assertTrue(AuctionPanelPage.resolve(service, shown).isEmpty(), "a sold listing cannot be bought again");
    }

    @Test
    void levelsReadAsRomanNumeralsUpToTen() {
        assertEquals("I", AuctionFormat.roman(1));
        assertEquals("IV", AuctionFormat.roman(4));
        assertEquals("X", AuctionFormat.roman(10));
        assertEquals("255", AuctionFormat.roman(255));
    }

    private static List<AuctionListing<String>> rows(List<AuctionListing<String>> all, AuctionPanelPage.Sort sort) {
        return AuctionPanelPage.browse(all, sort, "", 0, Function.identity()).rows();
    }

    private static final class Bank implements AuctionBank {
        final Map<UUID, Long> balances = new HashMap<>();

        @Override
        public long balance(UUID player) {
            return balances.getOrDefault(player, 0L);
        }

        @Override
        public boolean withdraw(UUID player, long amount) {
            if (balance(player) < amount) return false;
            balances.put(player, balance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(UUID player, long amount) {
            balances.put(player, balance(player) + amount);
            return true;
        }
    }

    private static final class Store implements AuctionStore<String> {
        private AuctionSnapshot<String> saved = AuctionSnapshot.empty();

        @Override
        public AuctionSnapshot<String> load() {
            return saved;
        }

        @Override
        public void save(AuctionSnapshot<String> snapshot) {
            saved = snapshot;
        }
    }
}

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
        var first = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "", 0, keys());
        assertEquals(3, first.count());
        assertEquals(16, first.rows().size());
        var last = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "", 99, keys());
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
        var all = List.of(cheapNew, cheapOld, old);
        assertEquals(List.of(cheapNew, cheapOld, old), rows(all, AuctionPanelPage.Sort.NEWEST));
        assertEquals(List.of(cheapNew, cheapOld, old), rows(all, AuctionPanelPage.Sort.CHEAPEST));
        assertEquals(List.of(old, cheapOld, cheapNew), rows(all, AuctionPanelPage.Sort.ENDING));
        assertEquals(AuctionPanelPage.Sort.NEWEST, AuctionPanelPage.Sort.ENDING.next());
    }

    /** The review case: "Recientes" is the order the service already returns, so it is shown as it comes. */
    @Test
    void recientesReusesTheServicesOrderWithoutSortingAgain() {
        Bank bank = new Bank();
        var clock = new MutableClock(NOW);
        var service = new AuctionHouseService<>(new AuctionHouseSettings(50, 1, 1_000_000, 0, Duration.ofHours(4)), bank,
            new Store(), clock);
        // Same second and different seconds, listed out of id order on purpose: the id breaks the tie.
        service.list(SELLER, "Martina", "b", 200);
        service.list(SELLER, "Martina", "a", 100);
        clock.now = NOW.plusSeconds(5);
        service.list(SELLER, "Martina", "c", 300);
        List<AuctionListing<String>> active = service.active();
        List<AuctionListing<String>> sorted = new ArrayList<>(active);
        sorted.sort(AuctionPanelPage.Sort.NEWEST.comparator());
        assertEquals(sorted, active, "the service's order is the panel's Recientes order");
        assertEquals(List.of("c", "a", "b"), active.stream().map(AuctionListing::item).toList());

        // Given in another order, Recientes keeps it: proof that it does not sort again.
        var reversed = active.reversed();
        assertEquals(reversed, AuctionPanelPage.browse(reversed, AuctionPanelPage.Sort.NEWEST, "", 0, keys()).rows());
    }

    /** The review case: paging through the same search does not normalize every listing's names again. */
    @Test
    void pagingASearchNormalizesEachListingOnlyOnce() {
        List<AuctionListing<String>> listings = new ArrayList<>();
        for (int i = 0; i < 40; i++) listings.add(listing(i, "Espada " + i, 10 + i, i, 60));
        int[] names = {0};
        var keys = new AuctionPanelPage.SearchKeys<String>(item -> { names[0]++; return item; });
        var first = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "espada", 0, keys);
        assertEquals(40, names[0]);
        assertEquals(40, keys.normalized());
        var second = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.NEWEST, "espada", 1, keys);
        var cheapest = AuctionPanelPage.browse(listings, AuctionPanelPage.Sort.CHEAPEST, "espada 3", 0, keys);
        assertEquals(40, names[0], "the second page and another order reuse the names");
        assertEquals(1, second.number());
        assertEquals(listings.subList(16, 32), second.rows());
        assertEquals("Espada 3", cheapest.rows().getFirst().item());
        assertEquals(16, first.rows().size());

        // A new listing is normalized once; sold ones are forgotten when they outnumber those on sale.
        var more = new ArrayList<>(listings);
        more.addFirst(listing(99, "Espada nueva", 5, 0, 60));
        AuctionPanelPage.browse(more, AuctionPanelPage.Sort.NEWEST, "espada", 0, keys);
        assertEquals(41, names[0]);
        AuctionPanelPage.browse(more.subList(0, 3), AuctionPanelPage.Sort.NEWEST, "espada", 0, keys);
        assertEquals(3, keys.size());
    }

    @Test
    void searchIgnoresAccentsAndCaseAndListsNamesThatStartWithItFirst() {
        var sword = listing(1, "Espada mágica", 100, 1, 60);
        var magic = listing(2, "Mágica espada", 100, 2, 60);
        var stone = listing(3, "Piedra", 100, 3, 60);
        var all = List.of(sword, magic, stone);
        var found = AuctionPanelPage.browse(all, AuctionPanelPage.Sort.NEWEST, "  MAGICA ", 0, keys());
        assertEquals(List.of(magic, sword), found.rows());
        // The seller's name matches too ("Tomás" sells the odd ids).
        var bySeller = AuctionPanelPage.browse(all, AuctionPanelPage.Sort.NEWEST, "tomas", 0, keys());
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

    private static AuctionPanelPage.SearchKeys<String> keys() {
        return new AuctionPanelPage.SearchKeys<>(Function.identity());
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static List<AuctionListing<String>> rows(List<AuctionListing<String>> all, AuctionPanelPage.Sort sort) {
        return AuctionPanelPage.browse(all, sort, "", 0, keys()).rows();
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

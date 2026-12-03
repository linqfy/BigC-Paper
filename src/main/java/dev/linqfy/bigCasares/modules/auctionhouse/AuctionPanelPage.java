package dev.linqfy.bigCasares.modules.auctionhouse;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/** One page of a grid in the auction panels (16 slots), with the order and search that produced it. */
record AuctionPanelPage<T>(int number, int count, List<T> rows) {
    static final int PAGE_SIZE = 16;

    /** Orders of the browse grid, cycled by its button. */
    enum Sort {
        NEWEST("Recientes"), CHEAPEST("Baratas"), ENDING("Por vencer");

        final String label;

        Sort(String label) {
            this.label = label;
        }

        Sort next() {
            return values()[(ordinal() + 1) % values().length];
        }

        <I> Comparator<AuctionListing<I>> comparator() {
            Comparator<AuctionListing<I>> newest = Comparator.<AuctionListing<I>, java.time.Instant>comparing(
                AuctionListing::createdAt).reversed()
                .thenComparing(Comparator.<AuctionListing<I>>comparingLong(AuctionListing::id).reversed());
            return switch (this) {
                case NEWEST -> newest;
                case CHEAPEST -> Comparator.<AuctionListing<I>>comparingLong(AuctionListing::price).thenComparing(newest);
                case ENDING -> Comparator.<AuctionListing<I>, java.time.Instant>comparing(AuctionListing::expiresAt)
                    .thenComparing(newest);
            };
        }
    }

    /** The {@code requested} page of {@code rows}, clamped to the pages that exist. */
    static <T> AuctionPanelPage<T> of(List<T> rows, int requested) {
        int count = Math.max(1, Math.ceilDiv(rows.size(), PAGE_SIZE));
        int number = Math.clamp(requested, 0, count - 1);
        int from = number * PAGE_SIZE;
        return new AuctionPanelPage<>(number, count, List.copyOf(rows.subList(from, Math.min(from + PAGE_SIZE, rows.size()))));
    }

    /**
     * Listings matching {@code query} (item name or seller, without accents or case; names that start with it first),
     * in the chosen order.
     */
    static <I> AuctionPanelPage<AuctionListing<I>> browse(List<AuctionListing<I>> listings, Sort sort, String query,
                                                          int requested, Function<I, String> name) {
        String words = normalize(query);
        List<AuctionListing<I>> sorted = new ArrayList<>(listings);
        sorted.sort(sort.comparator());
        if (words.isEmpty()) return of(sorted, requested);
        List<AuctionListing<I>> starts = new ArrayList<>();
        List<AuctionListing<I>> contains = new ArrayList<>();
        for (AuctionListing<I> listing : sorted) {
            String item = normalize(name.apply(listing.item()));
            if (item.startsWith(words)) starts.add(listing);
            else if (item.contains(words) || normalize(listing.sellerName()).contains(words)) contains.add(listing);
        }
        starts.addAll(contains);
        return of(starts, requested);
    }

    /**
     * The listing as it was shown, if it can still be bought exactly like that: a sold, withdrawn, expired or changed
     * listing is refused.
     */
    static <I> Optional<AuctionListing<I>> resolve(AuctionHouseService<I> service, AuctionListing<I> shown) {
        return service.find(shown.id()).filter(shown::equals);
    }

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT).strip().replaceAll("\\s+", " ");
    }
}

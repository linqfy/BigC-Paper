package dev.linqfy.bigCasares.modules.auctionhouse;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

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
            // The service's own order, which active() already returns.
            Comparator<AuctionListing<I>> newest = AuctionHouseService.NEWEST_FIRST::compare;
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
     *
     * @param newestFirst the listings in the service's order, as {@link AuctionHouseService#active()} returns them:
     *                    "Recientes" shows them as they come, without copying or sorting
     * @param keys        each listing's normalized names, kept between calls so paging a search does not redo them
     */
    static <I> AuctionPanelPage<AuctionListing<I>> browse(List<AuctionListing<I>> newestFirst, Sort sort, String query,
                                                          int requested, SearchKeys<I> keys) {
        List<AuctionListing<I>> ordered = newestFirst;
        if (sort != Sort.NEWEST) {
            ordered = new ArrayList<>(newestFirst);
            ordered.sort(sort.comparator());
        }
        String words = normalize(query);
        if (words.isEmpty()) return of(ordered, requested);
        List<AuctionListing<I>> starts = new ArrayList<>();
        List<AuctionListing<I>> contains = new ArrayList<>();
        for (AuctionListing<I> listing : ordered) {
            SearchKeys.Key key = keys.of(listing);
            if (key.item().startsWith(words)) starts.add(listing);
            else if (key.item().contains(words) || key.seller().contains(words)) contains.add(listing);
        }
        keys.retain(newestFirst);
        starts.addAll(contains);
        return of(starts, requested);
    }

    /** Each listing's item name and seller, normalized the first time a search sees it and kept while it is on sale. */
    static final class SearchKeys<I> {
        record Key(String item, String seller) {}

        private record Entry<I>(AuctionListing<I> listing, Key key) {}

        private final Function<I, String> name;
        private final Map<Long, Entry<I>> entries = new HashMap<>();
        private long normalized;

        SearchKeys(Function<I, String> name) {
            this.name = name;
        }

        Key of(AuctionListing<I> listing) {
            Entry<I> entry = entries.get(listing.id());
            // The service keeps the same record while a listing is on sale, so the identity check is the usual answer.
            if (entry == null || entry.listing() != listing && !entry.listing().equals(listing)) {
                entry = new Entry<>(listing, new Key(normalize(name.apply(listing.item())), normalize(listing.sellerName())));
                entries.put(listing.id(), entry);
                normalized++;
            }
            return entry.key();
        }

        /** Forgets sold, withdrawn and expired listings once they outnumber the ones on sale. */
        void retain(List<AuctionListing<I>> onSale) {
            if (entries.size() <= 2 * onSale.size() + 32) return;
            Set<Long> ids = new HashSet<>();
            for (AuctionListing<I> listing : onSale) ids.add(listing.id());
            entries.keySet().retainAll(ids);
        }

        /** How many listings were normalized so far. */
        long normalized() {
            return normalized;
        }

        int size() {
            return entries.size();
        }
    }

    /**
     * The listing as it was shown, if it can still be bought exactly like that: a sold, withdrawn, expired or changed
     * listing is refused.
     */
    static <I> Optional<AuctionListing<I>> resolve(AuctionHouseService<I> service, AuctionListing<I> shown) {
        return service.find(shown.id()).filter(shown::equals);
    }

    private static final Pattern MARKS = Pattern.compile("\\p{M}");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    static String normalize(String value) {
        if (value == null) return "";
        String plain = MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll("");
        return SPACES.matcher(plain.toLowerCase(Locale.ROOT).strip()).replaceAll(" ");
    }
}

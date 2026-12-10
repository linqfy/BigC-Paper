package dev.linqfy.bigCasares.modules.worldpacks;

import java.util.List;
import java.util.Optional;

/**
 * Pinned 26.2 releases of the Stardust Labs world datapacks. The archives stay on the
 * official CDN: their license allows server use and local modification but forbids
 * redistributing the packs (modified or not) as part of this plugin.
 */
public final class WorldPackCatalog {

    public static final String TERRALITH = "terralith";
    public static final String STRUCTORY = "structory";
    public static final String STRUCTORY_TOWERS = "structory-towers";
    public static final String NULLSCAPE = "nullscape";
    public static final String INCENDIUM = "incendium";
    public static final String TERRALITH_EXTRA_RECIPES = "terralith-extra-recipes";

    private static final List<WorldPack> PACKS = List.of(
        new WorldPack(
            TERRALITH,
            "terralith",
            "Terralith_26.2_v2.6.4.zip",
            "https://cdn.modrinth.com/data/8oi3bsk5/versions/CzijfXJQ/Terralith_26.2_v2.6.4.zip",
            "5ac86ed13cc9fc617cbb57e14ce02b1ecac2f2776c36f0536a519378e546e23e",
            3_001_471L
        ),
        new WorldPack(
            STRUCTORY,
            "structory",
            "Structory_v1.3.7.zip",
            "https://cdn.modrinth.com/data/aKCwCJlY/versions/OIcllpSf/Structory_v1.3.7.zip",
            "55f1281b61e556b80771788bb251a3723b3b771681f03149b049de13c89b6a40",
            1_258_400L
        ),
        new WorldPack(
            STRUCTORY_TOWERS,
            "structory-towers",
            "Structory_Towers_v1.0.17.zip",
            "https://cdn.modrinth.com/data/j3FONRYr/versions/uxUF2h4B/Structory_Towers_v1.0.17.zip",
            "90af7fddea07973fef035b0c99213cc6b4c2baafeeb9c7f8a230b6e256687aa0",
            488_685L
        ),
        new WorldPack(
            NULLSCAPE,
            "nullscape",
            "Nullscape_26.2_v1.2.20.zip",
            "https://cdn.modrinth.com/data/LPjGiSO4/versions/prWWpjSv/Nullscape_26.2_v1.2.20.zip",
            "ec7b0dfcd1add8c127c985dac1466a44168449b3b6641dd20e6b2e16153b66aa",
            343_740L
        ),
        new WorldPack(
            INCENDIUM,
            "incendium",
            "Incendium_26.2_v5.5.1.zip",
            "https://cdn.modrinth.com/data/ZVzW5oNS/versions/fCO5u5MF/Incendium_26.2_v5.5.1.zip",
            "6c433e07fe5c2a6f0431c97c8852ef07e59c1bb8760065348afcfa4191f3df61",
            4_172_491L
        ),
        new WorldPack(
            TERRALITH_EXTRA_RECIPES,
            "terralith-extra-recipes",
            "Terralith_Extra_Recipes_v1.1.zip",
            "https://cdn.modrinth.com/data/vxJkDDKy/versions/mCbvG2sw/Terralith_Extra_Recipes_v1.1.zip",
            "b9a1285a4c961e3cba2d43a780ed0ed3d6726d67c644bb358cbc81e840a0c64f",
            21_846L
        )
    );

    private WorldPackCatalog() {
    }

    public static List<WorldPack> packs() {
        return PACKS;
    }

    public static Optional<WorldPack> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        String normalized = id.trim().toLowerCase(java.util.Locale.ROOT);
        return PACKS.stream().filter(pack -> pack.id().equals(normalized)).findFirst();
    }
}

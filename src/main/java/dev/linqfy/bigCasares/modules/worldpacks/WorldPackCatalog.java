package dev.linqfy.bigCasares.modules.worldpacks;

import java.util.List;
import java.util.Optional;

/**
 * Pinned 26.2 releases of the world datapacks used by the server. Archives stay on their
 * official CDN or in the operator's local cache; nothing is redistributed with the plugin.
 * Stardust Labs and MIT packs may be patched locally, while all-rights-reserved packs are
 * installed byte-for-byte and balanced through the runtime loot guard.
 */
public final class WorldPackCatalog {

    public static final String TERRALITH = "terralith";
    public static final String STRUCTORY = "structory";
    public static final String STRUCTORY_TOWERS = "structory-towers";
    public static final String NULLSCAPE = "nullscape";
    public static final String INCENDIUM = "incendium";
    public static final String TERRALITH_EXTRA_RECIPES = "terralith-extra-recipes";
    public static final String TERRATONIC = "terratonic";
    public static final String CLIFFTREE = "clifftree";
    public static final String DUNGEONS_AND_TAVERNS = "dungeons-and-taverns";
    public static final String EXPLORIFY = "explorify";
    public static final String GRAND_CAPITALS = "grand-capitals";
    public static final String CRAZY_CHAMBERS = "crazy-chambers";
    public static final String WOODLAND_MANSIONS = "woodland-mansions";
    public static final String STRONGHOLDS = "strongholds";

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
        ),

        new WorldPack(
            TERRATONIC,
            TERRALITH,
            "terratonic-3.0.27.zip",
            "https://cdn.modrinth.com/data/3L2L6sWL/versions/cT2AsHrJ/terratonic-3.0.27.zip",
            "e86a86a0b25ba0c5029f2700fe998a207474b94d39fbc7fa3dfc570b517ad0d6",
            224_785L,
            true,
            TERRALITH,
            true
        ),
        new WorldPack(
            CLIFFTREE,
            "clifftree",
            "clifftree-3.3-datapack-26.2.zip",
            "https://cdn.modrinth.com/data/59ypHk8x/versions/7dJz6Ueu/clifftree-3.3-datapack-26.2.zip",
            "0004cfcbfebaae1bd5564f15ab88094e0a15ba1f67851c9954831050a1df656b",
            1_478_307L,
            false,
            "",
            false
        ),
        new WorldPack(
            DUNGEONS_AND_TAVERNS,
            "dungeons-and-taverns",
            "Dungeons_and_Taverns_v5.3.2.zip",
            "https://cdn.modrinth.com/data/tpehi7ww/versions/CS77UwHE/Dungeons%20and%20Taverns%20v5.3.2.zip",
            "4096cd6372e0f244efa0e85c4d884bd85afe665a84a050280acd483b3222b4f9",
            20_724_798L,
            false,
            "",
            true
        ),
        new WorldPack(
            EXPLORIFY,
            "explorify",
            "Explorify_v1.6.6_dp.zip",
            "https://cdn.modrinth.com/data/HSfsxuTo/versions/aQ2oh7MS/Explorify%20v1.6.6.dp.zip",
            "cb0843ae978063a7778fd4e1c2df34979e651c950ef81c1a239aa51f387c8bde",
            808_219L,
            false,
            "",
            true
        ),
        new WorldPack(
            GRAND_CAPITALS,
            "grand-capitals",
            "grand-capitals-v1.4.0-mc26.3.zip",
            "https://cdn.modrinth.com/data/ZvQgzPPs/versions/TE0c6CS4/grand-capitals-v1.4.0-mc26.3.zip",
            "304e28ab35b843dbeb86f11c23fbf3b74997774d4415ae9fb9a4d91a39c6155a",
            1_991_391L,
            false,
            "",
            true
        ),
        new WorldPack(
            CRAZY_CHAMBERS,
            "crazy-chambers",
            "crazy-chambers-v1.3.0-mc26.3.zip",
            "https://cdn.modrinth.com/data/FapP9XhG/versions/iLnrd3Zp/crazy-chambers-v1.3.0-mc26.3.zip",
            "61d6a2181acebda2d9fb8a4dccbd544fa789bac190bb542bb9fa5b091bc99c1d",
            1_069_419L,
            false,
            "",
            true
        ),
        new WorldPack(
            WOODLAND_MANSIONS,
            "woodland-mansions",
            "woodland-mansions-v1.5-mc26.3.zip",
            "https://cdn.modrinth.com/data/z4NIOLjI/versions/Hdtm1aTX/woodland-mansions-v1.5-mc26.3.zip",
            "dbf47c01dbd6985b058fdc513782f356fc9b3655b365c08cea56ee02b08d79b3",
            639_108L,
            false,
            "",
            true
        ),
        new WorldPack(
            STRONGHOLDS,
            "strongholds",
            "strongholds-v1.4-mc26.3.zip",
            "https://cdn.modrinth.com/data/tA5fSlQx/versions/YhF1CHoa/strongholds-v1.4-mc26.3.zip",
            "1438e42d88fb179c57037fac64d58750fb50ab9abe65083cb4cb57b1544af06d",
            457_931L,
            false,
            "",
            true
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

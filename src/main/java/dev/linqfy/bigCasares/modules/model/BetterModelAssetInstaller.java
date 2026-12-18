package dev.linqfy.bigCasares.modules.model;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.BetterModelPlatform;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class BetterModelAssetInstaller {

    private static final List<String> SAHUR_ASSETS = List.of(
        "boss_sahur.bbmodel",
        "bat_boss.bbmodel",
        "sakur.png"
    );

    private static final List<String> SAHUR_MODEL_KEYS = List.of("boss_sahur", "bat_boss");

    private static final List<String> BALLESTA_ASSETS = List.of(
        "ballesta_arkbien_animado.bbmodel"
    );

    private static final List<String> BALLESTA_MODEL_KEYS = List.of("ballesta_arkbien_animado");

    private static final List<String> TOXIC_MOB_ASSETS = List.of(
        "toxic_mob.bbmodel",
        "toxic_mob.png",
        "toxic_brute.bbmodel",
        "toxic_brute.png",
        "toxic_spitter.bbmodel",
        "toxic_spitter.png"
    );

    private static final List<String> TOXIC_MOB_MODEL_KEYS = List.of(
        "toxic_mob", "toxic_brute", "toxic_spitter"
    );

    private static final List<String> SIFT_ASSETS = List.of(
        "the_sift_blub.bbmodel",
        "the_sift_blub_tamed.bbmodel",
        "the_sift_singer.bbmodel",
        "the_sift_rift.bbmodel",
        "the_sift_rift_overworld.bbmodel",
        "the_sift_sifter.bbmodel",
        "the_sift_echo_golem.bbmodel",
        "the_sift_dark_sniffer.bbmodel"
    );

    private static final List<String> SIFT_MODEL_KEYS = List.of("the_sift_blub", "the_sift_blub_tamed", "the_sift_singer",
        "the_sift_rift", "the_sift_rift_overworld", "the_sift_sifter", "the_sift_echo_golem", "the_sift_dark_sniffer");

    private static final List<String> FRAGMENT_MODEL_KEYS = List.of(
        "bigcasares_frag_laburini", "bigcasares_frag_chancho_rayado", "bigcasares_frag_pollo_opa",
        "bigcasares_frag_pollo_abueno", "bigcasares_frag_peruano", "bigcasares_frag_boliviano",
        "bigcasares_frag_buka", "bigcasares_frag_tio_jeffrey", "bigcasares_frag_los_devs");

    private static final List<String> FRAGMENT_ASSETS = FRAGMENT_MODEL_KEYS.stream()
        .map(key -> key + ".bbmodel").toList();

    private static final String WHEELCHAIR_MODEL = "bigcasares_wheelchair";
    private static final String WHEELCHAIR_RIDER = "bigcasares_wheelchair_rider";

    private BetterModelAssetInstaller() { }

    public static void installSahurModels(JavaPlugin plugin) {
        install(plugin, SAHUR_ASSETS, SAHUR_MODEL_KEYS, "Sahur");
    }

    public static void installBallestaModel(JavaPlugin plugin) {
        install(plugin, BALLESTA_ASSETS, BALLESTA_MODEL_KEYS, "Ballesta Ark");
    }

    /**
     * Installs the three independent BetterModel visuals used by the Acid
     * Rain crawler, brute and spitter families.
     */
    public static void installToxicMobModel(JavaPlugin plugin) {
        install(plugin, TOXIC_MOB_ASSETS, TOXIC_MOB_MODEL_KEYS, "Toxic Mobs");
    }

    /**
     * Installs The Sift creature models converted from Mielon's The Sift by
     * {@code tools/convert_geckolib_bbmodel.py} (the Dark Sniffer's, a vanilla sniffer model with the mod's
     * texture, comes from {@code tools/generate_dark_sniffer_bbmodel.py}).
     */
    public static void installSiftModels(JavaPlugin plugin) {
        install(plugin, SIFT_ASSETS, SIFT_MODEL_KEYS, "The Sift");
    }

    /** Installs the models of the rare fragment entities. */
    public static void installFragmentModels(JavaPlugin plugin) {
        install(plugin, FRAGMENT_ASSETS, FRAGMENT_MODEL_KEYS, "Brainrot67");
    }

    /** Installs the wheelchair and the player rig that flips with it. */
    public static void installWheelchairModels(JavaPlugin plugin) {
        copy(plugin, "players", List.of(WHEELCHAIR_RIDER + ".bbmodel"), "Wheelchair");
        install(plugin, List.of(WHEELCHAIR_MODEL + ".bbmodel"), List.of(WHEELCHAIR_MODEL), "Wheelchair");
        if (BetterModel.limb(WHEELCHAIR_RIDER).isEmpty()) {
            // player-animation can be off in BetterModel: the chair still works, only its rider does not flip
            plugin.getLogger().warning("BetterModel did not load " + WHEELCHAIR_RIDER);
        }
    }

    private static void install(JavaPlugin plugin, List<String> assetNames, List<String> modelKeys, String label) {
        copy(plugin, "models", assetNames, label);
        BetterModelPlatform.ReloadResult result = BetterModel.platform().reload();
        if (result instanceof BetterModelPlatform.ReloadResult.Failure failure) {
            throw new IllegalStateException("BetterModel could not reload " + label + " assets", failure.throwable());
        }
        for (String modelKey : modelKeys) {
            if (BetterModel.model(modelKey).isEmpty()) {
                throw new IllegalStateException("BetterModel did not load " + modelKey);
            }
        }
    }

    /** Copies packaged files into one of BetterModel's folders: {@code models} or {@code players}. */
    private static void copy(JavaPlugin plugin, String folder, List<String> assetNames, String label) {
        Path target = BetterModel.platform().dataFolder().toPath().resolve(folder);
        try {
            Files.createDirectories(target);
            for (String fileName : assetNames) {
                String resource = "bettermodel/" + folder + "/" + fileName;
                byte[] packaged;
                try (InputStream stream = plugin.getResource(resource)) {
                    if (stream == null) throw new IllegalStateException("Missing packaged BetterModel asset: " + resource);
                    packaged = stream.readAllBytes();
                }
                Path file = target.resolve(fileName);
                if (!Files.isRegularFile(file) || !java.util.Arrays.equals(packaged, Files.readAllBytes(file))) {
                    Files.write(file, packaged);
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not install " + label + " BetterModel assets", exception);
        }
    }
}

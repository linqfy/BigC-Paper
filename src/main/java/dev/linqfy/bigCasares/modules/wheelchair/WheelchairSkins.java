package dev.linqfy.bigCasares.modules.wheelchair;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.manager.SkinManager;
import kr.toxicity.model.api.profile.ModelProfile;
import kr.toxicity.model.api.profile.ModelProfileInfo;
import kr.toxicity.model.api.profile.ModelProfileSkin;
import org.bukkit.entity.Player;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * La skin con la que gira el que va sentado. BetterModel la baja en segundo plano y, mientras tanto o si el jugador no
 * tiene (servidor offline), muestra un muñeco de colores: acá se pide de antemano y no se usa hasta que esté.
 */
final class WheelchairSkins {

    private static final String TEXTURES = "http://textures.minecraft.net/texture/";
    /** Las skins por defecto de Minecraft, en el orden en que el cliente las reparte: primero las de brazos finos. */
    private static final List<String> DEFAULTS = List.of(
        "1abc803022d8300ab7578b189294cce39622d9a404cdc00d3feacfdf45be6981", // alex
        "4c05ab9e07b3505dc3ec11370c3bdce5570ad2fb2b562e9b9dd9cf271f81aa44", // ari
        "daf3d88ccb38f11f74814e92053d92f7728ddb1a7955652a60e30cb27ae6659f", // efe
        "e5cdc3243b2153ab28a159861be643a4fc1e3c17d291cdd3e57a7f370ad676f3", // kai
        "dc0fcfaf2aa040a83dc0de4e56058d1bbb2ea40157501f3e7d15dc245e493095", // makena
        "90e75cd429ba6331cd210b9bd19399527ee3bab467b5a9f61cb8a27b177f6789", // noor
        "d5c4ee5ce20aed9e33e866c66caa37178606234b3721084bf01d13320fb2eb3f", // steve
        "b66bc80f002b10371e2fa23de6f230dd5e2f3affc2e15786f65bc9be4c6eb71a", // sunny
        "eee522611005acf256dbd152e992c60c0bb7978cb0f3127807700e478ad97664", // zuri
        "46acd06e8483b176e8ea39fc12fe105eb3a2a4970f5100057e9d84d4b60bdfa7",
        "6ac6ca262d67bcfb3dbc924ba8215a18195497c780058a5749de674217721892",
        "fece7017b1bb13926d1158864b283b8b930271f80a90482f174cca6a17e88236",
        "226c617fde5b1ba569aa08bd2cb6fd84c93337532a872b3eb7bf66bdd5b395f8",
        "7cb3ba52ddd5cc82c0b050c3f920f87da36add80165846f479079663805433db",
        "6c160fbd16adbc4bff2409e70180d911002aebcfa811eb6ec3d1040761aea6dd",
        "31f477eb1a7beee631c2ca64d06f8f68fa93a3386d04452ab27f43acdf1b60cb",
        "a3bd16079f764cd541e072e888fe43885e711f98658323db0f9a6045da91ee7a",
        "f5dddb41dcafef616e959c2817808e0be741c89ffbfed39134a13e75b811863d");

    private final SkinRequests requests = new SkinRequests();

    /** Pide la skin para que esté lista en el primer salto. */
    void preload(Player player) {
        ready(player);
    }

    /** El perfil a mostrar, o vacío si su skin todavía no llegó; en ese caso queda pedida, una vez. */
    Optional<ModelProfile.Uncompleted> ready(Player player) {
        ModelProfile own = ModelProfile.of(BukkitAdapter.adapt(player));
        ModelProfile.Uncompleted profile =
            (own.skin().skin() == null ? defaultProfile(player.getUniqueId()) : own).asUncompleted();
        SkinManager skins = BetterModel.platform().skinManager();
        boolean loaded = requests.ready(player.getUniqueId(), profile.info().id(),
            () -> skins.complete(profile).thenApply(skin -> skin != null && skin != skins.fallback()),
            System.currentTimeMillis());
        return loaded ? Optional.of(profile) : Optional.empty();
    }

    void forget(UUID player) {
        requests.forget(player);
    }

    /** La misma skin que el cliente le pone a ese jugador cuando no tiene una propia. */
    private static ModelProfile defaultProfile(UUID player) {
        int index = defaultIndex(player);
        String texture = DEFAULTS.get(index);
        UUID id = UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8));
        return ModelProfile.of(new ModelProfileInfo(id, "wheelchair_" + index),
            new ModelProfileSkin(URI.create(TEXTURES + texture), null, isSlim(index), ""));
    }

    static int defaultIndex(UUID player) {
        return Math.floorMod(player.hashCode(), DEFAULTS.size());
    }

    static boolean isSlim(int index) {
        return index < DEFAULTS.size() / 2;
    }
}

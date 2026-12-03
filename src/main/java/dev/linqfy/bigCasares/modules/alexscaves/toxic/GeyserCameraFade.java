package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.bukkit.entity.Player;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.bedrock.camera.CameraFade;
import org.geysermc.geyser.api.connection.GeyserConnection;

import java.awt.Color;

/**
 * The nuclear white screen for Bedrock players: Bedrock does not draw the Java text display, so it gets the client's
 * own camera fade instead. Only created when Geyser is on this server (nothing else in the module names Geyser's API).
 */
final class GeyserCameraFade implements NukeWhiteout.BedrockScreen {
    private final GeyserApi api = GeyserApi.api();

    @Override
    public boolean isBedrock(Player player) {
        return api.connectionByUuid(player.getUniqueId()) != null;
    }

    @Override
    public void fade(Player player, float inSeconds, float holdSeconds, float outSeconds) {
        GeyserConnection connection = api.connectionByUuid(player.getUniqueId());
        if (connection == null) {
            return;
        }
        connection.camera().sendCameraFade(CameraFade.builder()
            .color(Color.WHITE)
            .fadeInSeconds(inSeconds)
            .fadeHoldSeconds(holdSeconds)
            .fadeOutSeconds(outSeconds)
            .build());
    }
}

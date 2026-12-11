package dev.linqfy.bigCasares.modules.auth;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.map.MapView;

import java.net.InetAddress;
import java.util.UUID;

/** Login state of one online player. Only touched on the server thread. */
final class PlayerAuthState {

    final UUID playerId;
    final String name;
    final InetAddress address;
    final String addressKey;
    final long joinedAtMillis;
    AuthAccount account;
    Player onlinePlayer;
    LoginProgress progress;
    volatile boolean authenticated;
    boolean busy;
    int failures;
    boolean allowTeleport;
    boolean limboStashed;
    boolean limboReleased;
    boolean completingLogin;
    boolean verifiedInitialIdentity;
    Location returnLocation;
    InventoryStash.Stashed cachedStash;
    Component deferredJoinMessage;

    String pgpChallenge;
    long pgpChallengeExpiresAt;
    final StringBuilder pgpBuffer = new StringBuilder();
    OpenPgp.KeyRing pendingRegistrationKey;
    OpenPgp.KeyRing parsedPgpKey;
    final StringBuilder keyBuffer = new StringBuilder();

    String discordRequestId;
    String discordCode;
    long discordExpiresAt;
    long lastDiscordPromptAt;

    String friendApprover;
    long friendExpiresAt;

    long securityProofUntil;
    long nextPluginMessageAt;
    String pendingTotpSecret;
    MapView qrView;
    String pendingPattern;

    PlayerAuthState(UUID playerId, String name, InetAddress address, String addressKey, long joinedAtMillis,
                    AuthAccount account) {
        this.playerId = playerId;
        this.name = name;
        this.address = address;
        this.addressKey = addressKey;
        this.joinedAtMillis = joinedAtMillis;
        this.account = account;
        this.progress = new LoginProgress(account != null && account.requireTwoFactors());
    }

    boolean registered() {
        return account != null;
    }

    void clearDiscord() {
        discordRequestId = null;
        discordCode = null;
        discordExpiresAt = 0L;
    }
}

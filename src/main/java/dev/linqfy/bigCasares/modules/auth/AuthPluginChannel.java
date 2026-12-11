package dev.linqfy.bigCasares.modules.auth;

import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * {@code bigcasares:auth} plugin-message protocol so a client mod can log in silently with the player's OpenPGP
 * key. Every message starts with a type byte:
 * <ul>
 *   <li>S→C {@code 1 CHALLENGE}: UTF challenge, boolean registered. The mod signs the exact UTF-8 bytes
 *       (detached binary signature).</li>
 *   <li>C→S {@code 2 SIGNATURE}: unsigned short length + raw signature packet.</li>
 *   <li>C→S {@code 3 REGISTER_KEY}: int length + raw transferable public key, only for unregistered names; the
 *       server answers with a fresh CHALLENGE.</li>
 *   <li>S→C {@code 4 RESULT}: boolean success, UTF message.</li>
 * </ul>
 */
final class AuthPluginChannel implements PluginMessageListener {

    static final byte CHALLENGE = 1;
    static final byte SIGNATURE = 2;
    static final byte REGISTER_KEY = 3;
    static final byte RESULT = 4;

    private final AuthModule auth;

    AuthPluginChannel(AuthModule auth) {
        this.auth = auth;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!AuthModule.CHANNEL.equals(channel) || !auth.settings().pgpEnabled()) {
            return;
        }
        PlayerAuthState state = auth.state(player);
        long now = System.currentTimeMillis();
        if (state == null || state.authenticated || state.busy || now < state.nextPluginMessageAt) {
            return;
        }
        state.nextPluginMessageAt = now + 1_000L;
        if (!auth.allowAttempt(player, state)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            byte type = in.readByte();
            if (type == SIGNATURE) {
                byte[] signature = readPayload(in, in.readUnsignedShort(), OpenPgp.MAX_SIGNATURE_BYTES);
                auth.verifyPgp(player, state, signature);
            } else if (type == REGISTER_KEY && !state.registered()) {
                byte[] key = readPayload(in, in.readInt(), OpenPgp.MAX_KEY_RING_BYTES);
                auth.registerPgpKey(player, state, () -> OpenPgp.parseKeyRing(key),
                    () -> {
                        state.nextPluginMessageAt = 0L;
                        sendChallenge(auth, player, state);
                    });
            } else {
                throw new IOException("Unexpected PGP message type");
            }
        } catch (IOException ex) {
            auth.fail(player, state, "Mensaje PGP inválido.");
            sendResult(auth, player, false, "invalid");
        }
    }

    private static byte[] readPayload(DataInputStream in, int length, int limit) throws IOException {
        if (length <= 0 || length > limit || length != in.available()) {
            throw new IOException("Invalid PGP payload length");
        }
        return in.readNBytes(length);
    }

    static void sendChallenge(AuthModule auth, Player player, PlayerAuthState state) {
        if (state == null || !auth.settings().pluginChannel() || !auth.settings().pgpEnabled()) {
            return;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(CHALLENGE);
            out.writeUTF(auth.challengeFor(state));
            out.writeBoolean(state.registered());
        } catch (IOException ex) {
            return;
        }
        player.sendPluginMessage(auth.plugin(), AuthModule.CHANNEL, bytes.toByteArray());
    }

    static void sendResult(AuthModule auth, Player player, boolean success, String message) {
        if (!auth.settings().pluginChannel() || !player.getListeningPluginChannels().contains(AuthModule.CHANNEL)) {
            return;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(RESULT);
            out.writeBoolean(success);
            out.writeUTF(message);
        } catch (IOException ex) {
            return;
        }
        player.sendPluginMessage(auth.plugin(), AuthModule.CHANNEL, bytes.toByteArray());
    }
}

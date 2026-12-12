package dev.linqfy.bigCasares.modules.auth;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Server-local secret used to sign premium tickets and to store addresses only as keyed hashes, so account files
 * never contain raw IPs.
 */
public final class AuthSecret {

    private final byte[] key;

    AuthSecret(byte[] key) {
        this.key = key.clone();
    }

    public static AuthSecret loadOrCreate(Path file, SecureRandom random) throws IOException {
        AuthFiles.privateDirectory(file.getParent());
        if (Files.exists(file)) {
            AuthFiles.privateFile(file);
            try {
                byte[] stored = HexFormat.of().parseHex(Files.readString(file, StandardCharsets.US_ASCII).strip());
                if (stored.length >= 32) {
                    return new AuthSecret(stored);
                }
            } catch (IllegalArgumentException ex) {
                throw new IOException("Invalid authentication key file", ex);
            }
            throw new IOException("Authentication key file is too short");
        }
        byte[] fresh = new byte[32];
        random.nextBytes(fresh);
        AuthFiles.write(file, HexFormat.of().formatHex(fresh).getBytes(StandardCharsets.US_ASCII));
        return new AuthSecret(fresh);
    }

    String encryptTotp(String accountKey, String plaintext, SecureRandom random) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] ciphertext = cryptTotp(Cipher.ENCRYPT_MODE, accountKey, nonce, plaintext.getBytes(StandardCharsets.US_ASCII));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + ciphertext.length)
            .put(nonce).put(ciphertext).array());
    }

    String decryptTotp(String accountKey, String encrypted) {
        byte[] bytes = Base64.getDecoder().decode(encrypted);
        if (bytes.length < 28) {
            throw new IllegalArgumentException("Truncated encrypted TOTP secret");
        }
        return new String(cryptTotp(Cipher.DECRYPT_MODE, accountKey, Arrays.copyOf(bytes, 12),
            Arrays.copyOfRange(bytes, 12, bytes.length)), StandardCharsets.US_ASCII);
    }

    private byte[] cryptTotp(int mode, String accountKey, byte[] nonce, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(derive("auth-totp-v1"), "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(accountKey.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not process encrypted TOTP secret", ex);
        }
    }

    public byte[] ticketKey() {
        return derive("premium-ticket");
    }

    public byte[] addressHash(InetAddress address) {
        return Arrays.copyOf(mac(derive("address"), address.getAddress()), 16);
    }

    public String addressKey(InetAddress address) {
        return HexFormat.of().formatHex(addressHash(address));
    }

    private byte[] derive(String purpose) {
        return mac(key, purpose.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] mac(byte[] secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }
}

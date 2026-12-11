package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** One YAML file per account under {@code data/auth/accounts}, keyed by the lower-cased name. */
public final class AuthAccountStore {

    private final Path directory;
    private final AuthSecret secret;
    private final SecureRandom random;
    private final Map<String, AuthAccount> cache = new HashMap<>();

    public AuthAccountStore(Path directory, AuthSecret secret, SecureRandom random) {
        this.directory = directory;
        this.secret = secret;
        this.random = random;
    }

    public synchronized Optional<AuthAccount> find(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return Optional.ofNullable(cache.computeIfAbsent(key, this::load));
    }

    public synchronized boolean create(AuthAccount account) {
        if (find(account.name()).isPresent()) {
            return false;
        }
        save(account);
        cache.put(account.key(), account);
        return true;
    }

    public CompletableFuture<Boolean> createAsync(AuthAccount account, AsyncPersistence persistence) {
        EncodedAccount encoded;
        synchronized (this) {
            if (find(account.name()).isPresent()) {
                return CompletableFuture.completedFuture(false);
            }
            encoded = prepareSave(account);
            cache.put(account.key(), account);
        }
        return persistence.submit("account:" + encoded.key(), () -> {
            writeEncoded(encoded);
            return true;
        }).whenComplete((created, failure) -> {
            if (failure != null) {
                synchronized (AuthAccountStore.this) {
                    cache.remove(encoded.key(), account);
                }
            }
        });
    }

    public synchronized boolean delete(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        try {
            boolean deleted = Files.deleteIfExists(file(key));
            cache.remove(key);
            if (deleted) {
                AuthFiles.syncDirectory(directory);
            }
            return deleted;
        } catch (IOException ex) {
            throw new AccountFileException("Could not delete auth account " + key, ex);
        }
    }

    boolean delete(String name, AsyncPersistence persistence) {
        if (persistence == null) return delete(name);
        return persistence.submit("account:" + name.toLowerCase(Locale.ROOT), () -> delete(name)).join();
    }

    public void save(AuthAccount account) {
        writeEncoded(prepareSave(account));
    }

    public CompletableFuture<Void> saveAsync(AuthAccount account, AsyncPersistence persistence) {
        EncodedAccount encoded = prepareSave(account);
        return persistence.run("account:" + encoded.key(), () -> {
            synchronized (this) {
                if (cache.get(encoded.key()) != account) return;
            }
            writeEncoded(encoded);
        });
    }

    private synchronized EncodedAccount prepareSave(AuthAccount account) {
        AuthAccount cached = cache.get(account.key());
        if (cached != null && cached != account) {
            throw new IllegalStateException("Could not save replaced auth account " + account.key());
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("name", account.name());
        yaml.set("registered-at", account.registeredAtMillis());
        writeSecret(yaml, "password", account.password());
        if (account.totpSecret() != null) {
            yaml.set("totp.encrypted-v1", secret.encryptTotp(account.key(), account.totpSecret(), random));
            yaml.set("totp.last-step", account.totpLastStep());
        }
        yaml.set("recovery-codes", account.recoveryDigests());
        byte[] ring = account.pgpKeyRing();
        if (ring != null) {
            yaml.set("pgp.key-ring", Base64.getEncoder().encodeToString(ring));
            yaml.set("pgp.fingerprint", account.pgpFingerprint());
        }
        writeSecret(yaml, "pattern", account.pattern());
        yaml.set("premium.enabled", account.premium());
        yaml.set("premium.uuid", account.premiumId() == null ? null : account.premiumId().toString());
        yaml.set("trusted-friends", account.trustedFriends().stream().sorted().toList());
        yaml.set("require-two-factors", account.requireTwoFactors());
        yaml.set("discord-login", account.discordLogin());
        yaml.set("last-login.address", account.lastAddressHash());
        yaml.set("last-login.at", account.lastLoginAtMillis());
        return new EncodedAccount(account.key(), file(account.key()), yaml.saveToString().getBytes(StandardCharsets.UTF_8));
    }

    private static void writeEncoded(EncodedAccount encoded) {
        try {
            AuthFiles.write(encoded.target(), encoded.bytes());
        } catch (IOException ex) {
            throw new AccountFileException("Could not save auth account " + encoded.key(), ex);
        }
    }

    private record EncodedAccount(String key, Path target, byte[] bytes) {
    }

    private AuthAccount load(String key) {
        Path path = file(key);
        if (Files.notExists(path)) {
            return null;
        }
        try {
            AuthFiles.privateFile(path);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(path, StandardCharsets.UTF_8));
            return decode(key, yaml);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException | IllegalStateException ex) {
            throw new AccountFileException("Could not read auth account " + key, ex);
        }
    }

    private AuthAccount decode(String key, YamlConfiguration yaml) {
        AuthAccount account = new AuthAccount(yaml.getString("name", key), yaml.getLong("registered-at"));
        if (!account.key().equals(key)) {
            throw new IllegalArgumentException("Account name does not match filename");
        }
        account.password(readSecret(yaml.getConfigurationSection("password")));
        String legacyTotp = yaml.getString("totp.secret");
        String encryptedTotp = yaml.getString("totp.encrypted-v1");
        String totp = encryptedTotp == null ? legacyTotp : secret.decryptTotp(key, encryptedTotp);
        if (totp != null) {
            account.totpSecret(totp);
            account.totpLastStep(yaml.getLong("totp.last-step", Long.MIN_VALUE));
        }
        account.recoveryDigests(yaml.getStringList("recovery-codes"));
        String ring = yaml.getString("pgp.key-ring");
        if (ring != null) {
            account.pgpKey(Base64.getDecoder().decode(ring), yaml.getString("pgp.fingerprint"));
        }
        account.pattern(readSecret(yaml.getConfigurationSection("pattern")));
        String premiumId = yaml.getString("premium.uuid");
        account.premium(yaml.getBoolean("premium.enabled"), premiumId == null ? null : UUID.fromString(premiumId));
        yaml.getStringList("trusted-friends").forEach(account::trust);
        account.requireTwoFactors(yaml.getBoolean("require-two-factors"));
        account.discordLogin(yaml.getBoolean("discord-login", true));
        account.recordLogin(yaml.getString("last-login.address"), yaml.getLong("last-login.at"));
        if (legacyTotp != null) {
            save(account);
        }
        return account;
    }

    static final class AccountFileException extends IllegalStateException {
        AccountFileException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private Path file(String key) {
        String safe = key.matches("[a-z0-9_.\\-]{1,32}") && !key.startsWith(".")
            ? key
            : "_" + HexFormat.of().formatHex(key.getBytes(StandardCharsets.UTF_8));
        return directory.resolve(safe + ".yml");
    }

    private static void writeSecret(YamlConfiguration yaml, String path, PasswordHasher.HashedSecret secret) {
        if (secret == null) {
            return;
        }
        yaml.set(path + ".algorithm", secret.algorithm());
        yaml.set(path + ".iterations", secret.iterations());
        yaml.set(path + ".salt", secret.salt());
        yaml.set(path + ".hash", secret.hash());
    }

    private static PasswordHasher.HashedSecret readSecret(ConfigurationSection section) {
        if (section == null) {
            return null;
        }
        return new PasswordHasher.HashedSecret(
            section.getString("algorithm"), section.getInt("iterations"),
            section.getString("salt"), section.getString("hash"));
    }
}

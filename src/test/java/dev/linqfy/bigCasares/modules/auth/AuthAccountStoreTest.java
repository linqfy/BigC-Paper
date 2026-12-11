package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class AuthAccountStoreTest {

    private final AuthSecret secret = new AuthSecret(new byte[32]);
    private final SecureRandom random = new SecureRandom();

    @Test
    void roundTripsEveryField(@TempDir Path directory) throws Exception {
        AuthAccount account = new AuthAccount("Steve", 1234L);
        account.password(new PasswordHasher.HashedSecret("pbkdf2-sha256", 1000, "c2FsdA==", "aGFzaA=="));
        account.totpSecret("JBSWY3DPEHPK3PXP");
        account.totpLastStep(42L);
        account.recoveryDigests(List.of("aa", "bb"));
        account.pgpKey(new byte[] {1, 2, 3}, "ABCDEF");
        account.pattern(new PasswordHasher.HashedSecret("pbkdf2-sha256", 1000, "cA==", "cQ=="));
        UUID premiumId = UUID.randomUUID();
        account.premium(true, premiumId);
        account.trust("Alex");
        account.requireTwoFactors(true);
        account.discordLogin(false);
        account.recordLogin("cafe", 99L);
        assertTrue(store(directory).create(account));
        assertFalse(Files.readString(directory.resolve("steve.yml")).contains(account.totpSecret()));

        AuthAccount loaded = store(directory).find("STEVE").orElseThrow();

        assertEquals("Steve", loaded.name());
        assertEquals(1234L, loaded.registeredAtMillis());
        assertEquals(account.password(), loaded.password());
        assertEquals("JBSWY3DPEHPK3PXP", loaded.totpSecret());
        assertEquals(42L, loaded.totpLastStep());
        assertEquals(List.of("aa", "bb"), loaded.recoveryDigests());
        assertArrayEquals(new byte[] {1, 2, 3}, loaded.pgpKeyRing());
        assertEquals("ABCDEF", loaded.pgpFingerprint());
        assertEquals(account.pattern(), loaded.pattern());
        assertTrue(loaded.premium());
        assertEquals(premiumId, loaded.premiumId());
        assertTrue(loaded.trusts("alex"));
        assertTrue(loaded.requireTwoFactors());
        assertFalse(loaded.discordLogin());
        assertEquals("cafe", loaded.lastAddressHash());
        assertEquals(99L, loaded.lastLoginAtMillis());
    }

    @Test
    void keepsUnusualNamesInsideTheDirectory(@TempDir Path directory) throws Exception {
        AuthAccountStore store = store(directory);
        store.create(new AuthAccount(".BedrockGuy", 1L));
        store.create(new AuthAccount("../evil", 1L));

        try (var files = Files.list(directory)) {
            assertEquals(2, files.filter(path -> path.getFileName().toString().startsWith("_")).count());
        }
        assertTrue(store(directory).find(".bedrockguy").isPresent());
        assertTrue(store.delete("../evil"));
        assertTrue(store.find("../evil").isEmpty());
    }

    @Test
    void migratesLegacyTotpAndRetainsCorruptAccounts(@TempDir Path directory) throws Exception {
        Path legacy = directory.resolve("steve.yml");
        Files.writeString(legacy, "name: Steve\ntotp:\n  secret: JBSWY3DPEHPK3PXP\n  last-step: 7\n");
        Path corrupt = directory.resolve("alex.yml");
        String damaged = "name: Alex\npremium:\n  uuid: invalid\n";
        Files.writeString(corrupt, damaged);

        AuthAccountStore store = store(directory);
        AuthAccount account = store.find("Steve").orElseThrow();
        assertEquals("JBSWY3DPEHPK3PXP", account.totpSecret());
        assertEquals(7L, account.totpLastStep());
        assertTrue(Files.readString(legacy).contains("encrypted-v1:"));
        assertFalse(Files.readString(legacy).contains(account.totpSecret()));
        assertThrows(AuthAccountStore.AccountFileException.class, () -> store.find("Alex"));
        assertThrows(AuthAccountStore.AccountFileException.class, () -> store.create(new AuthAccount("Alex", 0L)));
        assertEquals(damaged, Files.readString(corrupt));
        if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(legacy));
            assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(directory));
        }
    }

    @Test
    void rejectsDuplicateCreationAndReadsAfterAMiss(@TempDir Path directory) {
        AuthAccountStore first = store(directory);
        AuthAccountStore second = store(directory);
        assertTrue(first.find("Steve").isEmpty());
        assertTrue(second.create(new AuthAccount("Steve", 7L)));
        assertFalse(first.create(new AuthAccount("Steve", 9L)));
        assertEquals(7L, first.find("Steve").orElseThrow().registeredAtMillis());
    }

    @Test
    void preservesAnInvalidServerKey(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("secret.key");
        Files.writeString(file, "not-hex");
        assertThrows(java.io.IOException.class, () -> AuthSecret.loadOrCreate(file, random));
        assertEquals("not-hex", Files.readString(file));
    }

    @Test
    void createsAndSavesAccountsAsynchronously(@TempDir Path directory) throws Exception {
        AuthAccountStore writer = store(directory);
        AuthAccount account = new AuthAccount("AsyncPlayer", 500L);
        try (AsyncPersistence persistence = new AsyncPersistence("auth-account-test")) {
            assertTrue(writer.createAsync(account, persistence).get(5, TimeUnit.SECONDS));
            assertFalse(writer.createAsync(new AuthAccount("AsyncPlayer", 999L), persistence)
                .get(5, TimeUnit.SECONDS));
            account.recordLogin("addr-1", 700L);
            writer.saveAsync(account, persistence).get(5, TimeUnit.SECONDS);
        }
        AuthAccount reloaded = store(directory).find("asyncplayer").orElseThrow();
        assertEquals("addr-1", reloaded.lastAddressHash());
        assertEquals(700L, reloaded.lastLoginAtMillis());
    }

    private AuthAccountStore store(Path directory) {
        return new AuthAccountStore(directory, secret, random);
    }
}

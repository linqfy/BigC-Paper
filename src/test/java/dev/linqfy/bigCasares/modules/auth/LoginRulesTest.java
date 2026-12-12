package dev.linqfy.bigCasares.modules.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LoginRulesTest {

    @Test
    void singleFactorAccountsNeedOneMethod() {
        LoginProgress progress = new LoginProgress(false);
        assertFalse(progress.complete());
        assertTrue(progress.satisfy(AuthMethod.PATTERN));
    }

    @Test
    void twoFactorAccountsNeedTwoDistinctManualMethods() {
        LoginProgress progress = new LoginProgress(true);
        assertFalse(progress.satisfy(AuthMethod.PASSWORD));
        assertFalse(progress.satisfy(AuthMethod.PASSWORD));
        assertTrue(progress.satisfy(AuthMethod.TOTP));
    }

    @Test
    void onlyExplicitAdminOverrideCanSkipTwoFactors() {
        LoginProgress progress = new LoginProgress(true);
        assertFalse(progress.satisfy(AuthMethod.PREMIUM));
        assertFalse(progress.satisfy(AuthMethod.BEDROCK));
        assertFalse(progress.satisfy(AuthMethod.PASSWORD));
        assertTrue(progress.satisfy(AuthMethod.TOTP));
        assertTrue(new LoginProgress(true).satisfy(AuthMethod.ADMIN));
        assertTrue(new LoginProgress(false).satisfy(AuthMethod.PREMIUM));
    }

    @Test
    void limiterLocksAfterRepeatedFailuresAndExpires() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, 60_000L, 600_000L);

        assertFalse(limiter.recordFailure("a", 0L));
        assertFalse(limiter.recordFailure("a", 1_000L));
        assertTrue(limiter.recordFailure("a", 2_000L));
        assertEquals(599_000L, limiter.lockRemainingMillis("a", 3_000L));
        assertEquals(0L, limiter.lockRemainingMillis("b", 3_000L));
        assertEquals(0L, limiter.lockRemainingMillis("a", 602_001L));
    }

    @Test
    void limiterForgetsFailuresOutsideTheWindow() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(2, 10_000L, 60_000L);

        assertFalse(limiter.recordFailure("a", 0L));
        assertFalse(limiter.recordFailure("a", 20_000L));
        limiter.recordAccountSuccess("a");
        assertTrue(limiter.recordFailure("a", 21_000L));
    }

    @Test
    void accountBackoffSurvivesOtherLoginsAndGrowsAcrossConnections() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, 60_000L, 600_000L);
        limiter.recordAccountFailure("steve", 0L);
        assertEquals(1_000L, limiter.accountLockRemainingMillis("steve", 0L));
        limiter.recordAccountSuccess("alex");
        assertEquals(500L, limiter.accountLockRemainingMillis("steve", 500L));
        limiter.recordAccountFailure("steve", 1_000L);
        assertEquals(2_000L, limiter.accountLockRemainingMillis("steve", 1_000L));
        limiter.recordAccountSuccess("steve");
        assertEquals(0L, limiter.accountLockRemainingMillis("steve", 1_000L));
    }

    @Test
    void floodgatePrefixMustSeparateBedrockFromTheJavaNameSpace() {
        assertTrue(FloodgateIdentity.hasDistinctPrefix(".Steve", "."));
        assertFalse(FloodgateIdentity.hasDistinctPrefix("Steve", ""));
        assertFalse(FloodgateIdentity.hasDistinctPrefix("_Steve", "_"));
        assertFalse(FloodgateIdentity.hasDistinctPrefix("Steve", "."));
    }

    @Test
    void accountListsConfiguredMethods() {
        AuthAccount account = new AuthAccount("Steve", 0L);
        assertTrue(account.configuredMethods().isEmpty());

        account.password(new PasswordHasher.HashedSecret("pbkdf2-sha256", 1000, "c2FsdA==", "aGFzaA=="));
        account.trust("Alex");
        assertTrue(account.trusts("ALEX"));
        assertEquals(java.util.Set.of(AuthMethod.PASSWORD, AuthMethod.FRIEND), account.configuredMethods());
    }
}

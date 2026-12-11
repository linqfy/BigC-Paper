package dev.linqfy.bigCasares.modules.auth;

/** Ways to prove ownership of an offline-mode name. */
public enum AuthMethod {
    PASSWORD("contraseña", false),
    PATTERN("patrón", false),
    TOTP("app autenticadora", false),
    RECOVERY_CODE("código de recuperación", false),
    DISCORD("Discord", false),
    PGP("firma PGP", false),
    FRIEND("amigo de confianza", false),
    PREMIUM("cuenta premium", true),
    BEDROCK("cuenta Xbox (Bedrock)", true),
    ADMIN("admin", true);

    private final String displayName;
    private final boolean automatic;

    AuthMethod(String displayName, boolean automatic) {
        this.displayName = displayName;
        this.automatic = automatic;
    }

    public String displayName() {
        return displayName;
    }

    /** Whether the method requires no in-game input. */
    public boolean automatic() {
        return automatic;
    }
}

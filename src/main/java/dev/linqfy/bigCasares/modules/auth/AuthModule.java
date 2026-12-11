package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.PluginModule;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.BukkitRuntimeRegistrations;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.auth.premium.MojangProfiles;
import dev.linqfy.bigCasares.modules.auth.premium.MojangSessionClient;
import dev.linqfy.bigCasares.modules.auth.premium.PremiumTicket;
import dev.linqfy.bigCasares.modules.auth.premium.PremiumVerifierServer;
import dev.linqfy.bigCasares.modules.discord.DiscordGateway;
import dev.linqfy.bigCasares.modules.discord.DiscordIntegrationModule;
import dev.linqfy.bigCasares.modules.moderation.AuditEvent;
import dev.linqfy.bigCasares.modules.moderation.AuditSeverity;
import dev.linqfy.bigCasares.modules.servercontrol.VanishSessionRegistry;
import dev.linqfy.bigCasares.platform.ClientPlatform;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Login system for an offline-mode server. Until a player proves ownership of their name they wait in an empty
 * void world with their inventory stashed on disk, so they see no items, coordinates, terrain or players.
 *
 * <p>Automatic logins: premium Java accounts (verified against Mojang by the built-in verifier), Bedrock players
 * authenticated by Floodgate with a distinct name prefix. Manual methods: password,
 * authenticator app (QR on a map), one-time recovery codes, Discord DM approval or code, OpenPGP challenge
 * signatures (chat or a client mod over {@code bigcasares:auth}), a chest pattern lock and approval by a trusted
 * friend. Any account may require two different manual methods.
 */
public final class AuthModule implements PluginModule {

    static final String PREFIX = "§8[§dLogin§8] §7";
    static final String CHANNEL = "bigcasares:auth";
    private static final long PREAUTH_MILLIS = 60_000L;
    private static final long CHALLENGE_MILLIS = 5 * 60_000L;
    private static final long REQUEST_MILLIS = 2 * 60_000L;
    private static final Set<String> RESERVED_PASSWORDS = Set.of(
        "discord", "pgp", "patron", "pattern", "amigo", "friend", "codigo", "code");

    private final JavaPlugin plugin;
    private final Function<UUID, ClientPlatform> platforms;
    private final Supplier<DiscordIntegrationModule> discord;
    private final VanishSessionRegistry vanish;
    private final SecureRandom random = new SecureRandom();
    private final Semaphore premiumIo = new Semaphore(4);
    private final Map<UUID, PlayerAuthState> states = new ConcurrentHashMap<>();
    private final InventoryCustody custody = playerId -> {
        PlayerAuthState state = states.get(playerId);
        return state != null && !state.authenticated;
    };
    private final Map<ConnectionKey, PreAuth> preAuthorized = new ConcurrentHashMap<>();
    private final Map<ConnectionKey, OriginalSpawn> originalSpawns = new ConcurrentHashMap<>();
    private final Map<String, PlayerAuthState> connectedNames = new ConcurrentHashMap<>();
    private final Map<String, PlayerAuthState> discordRequests = new ConcurrentHashMap<>();
    private final Map<String, Long> lastDiscordPromptByName = new ConcurrentHashMap<>();

    private AuthSettings settings;
    private AuthAccountStore accounts;
    private InventoryStash stash;
    private AuthSecret secret;
    private PasswordHasher hasher;
    private AuthHashExecutor hashExecutor;
    private AuthHashExecutor registrationExecutor;
    private AuthHashExecutor pgpExecutor;
    private AsyncPersistence persistence;
    private Executor mainThread;
    private LoginAttemptLimiter limiter;
    private PremiumGate premiumGate;
    private MojangProfiles mojangProfiles;
    private PremiumVerifierServer verifier;
    private World limbo;
    private Location limboSpawn;
    private NamespacedKey restoredStashKey;
    private NamespacedKey restoreCheckpointKey;
    private NamespacedKey premiumCookieKey;
    private volatile RuntimeRegistrationScope scope;
    private RuntimeRegistrationScope compatibilityScope;
    private boolean onlineModeServer;
    private FloodgateIdentity floodgate;

    public AuthModule(JavaPlugin plugin, Function<UUID, ClientPlatform> platforms,
                      Supplier<DiscordIntegrationModule> discord, VanishSessionRegistry vanish) {
        this.plugin = plugin;
        this.platforms = platforms;
        this.discord = discord;
        this.vanish = vanish;
    }

    @Override
    public String getId() {
        return "auth-system";
    }

    @Override
    public void onEnable() {
        RuntimeRegistrationScope owned = new RuntimeRegistrationScope();
        this.compatibilityScope = owned;
        onEnable(owned);
    }

    @Override
    public void onEnable(RuntimeRegistrationScope scope) {
        this.scope = scope;
        BukkitRuntimeRegistrations registrations = new BukkitRuntimeRegistrations(plugin, scope);
        registrations.ownCloseable("auth-command-log-guard", CredentialCommandLogGuard.install());
        this.settings = AuthSettings.load(plugin.getConfig());
        Path data = plugin.getDataFolder().toPath().resolve("data").resolve("auth");
        try {
            this.secret = AuthSecret.loadOrCreate(data.resolve("secret.key"), random);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not prepare data/auth/secret.key", ex);
        }
        this.accounts = new AuthAccountStore(data.resolve("accounts"), secret, random);
        this.stash = new InventoryStash(data.resolve("stash"));
        this.hasher = new PasswordHasher(settings.pbkdf2Iterations(), random);
        this.limiter = new LoginAttemptLimiter(settings.lockoutFailures(), settings.lockoutWindowMillis(),
            settings.lockoutMillis());
        this.premiumGate = new PremiumGate(secret, accounts::find, System::currentTimeMillis);
        this.floodgate = FloodgateIdentity.load(plugin.getServer().getPluginManager());
        this.mojangProfiles = new MojangProfiles("https://api.mojang.com");
        this.restoredStashKey = new NamespacedKey(plugin, "auth_restored_stash");
        this.restoreCheckpointKey = new NamespacedKey(plugin, "auth_restore_checkpoint");
        this.premiumCookieKey = NamespacedKey.fromString(PremiumVerifierServer.COOKIE_KEY);
        this.onlineModeServer = Bukkit.getOnlineMode();
        this.limbo = LimboWorld.createOrLoad(settings.limboWorld());
        this.limboSpawn = LimboWorld.spawn(limbo);
        scope.register("auth-state", this::clearState);

        this.hashExecutor = registrations.ownCloseable("auth-hash-executor", new AuthHashExecutor(2, 32));
        this.registrationExecutor = registrations.ownCloseable("auth-registration-executor", new AuthHashExecutor(1, 8));
        this.pgpExecutor = registrations.ownCloseable("auth-pgp-executor", new AuthHashExecutor(1, 16));
        this.persistence = registrations.ownCloseable("auth-persistence", new AsyncPersistence("bigcasares-auth-io"));
        this.mainThread = AsyncPersistence.mainThread(plugin, scope);
        var services = plugin.getServer().getServicesManager();
        try {
            services.register(InventoryCustody.class, custody, plugin, org.bukkit.plugin.ServicePriority.Normal);
            registrations.ownCleanup("auth-inventory-custody", () -> services.unregister(InventoryCustody.class, custody));
        } catch (RuntimeException | Error failure) {
            try {
                services.unregister(InventoryCustody.class, custody);
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        registrations.registerListener("auth-listener", new AuthListener(this));
        AuthCommands commands = new AuthCommands(this);
        for (String label : List.of("login", "register", "auth", "premium")) {
            var command = plugin.getCommand(label);
            if (command != null) {
                registrations.bindCommand("auth-command-" + label, command, commands, commands);
            }
        }
        if (settings.pluginChannel()) {
            AuthPluginChannel channel = new AuthPluginChannel(this);
            var messenger = plugin.getServer().getMessenger();
            messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
            messenger.registerIncomingPluginChannel(plugin, CHANNEL, channel);
            registrations.ownCleanup("auth-plugin-channel", () -> {
                messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, channel);
                messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
            });
        }
        registrations.scheduleRepeating("auth-ticker", this::tick, 20L, 20L);
        startPremiumVerifier(registrations);
        DiscordGateway gateway = discordGateway();
        if (gateway != null) {
            gateway.setLoginApprovalHandler(this::onDiscordDecision);
            registrations.ownCleanup("auth-discord-handler", () -> gateway.setLoginApprovalHandler(null));
        }
        // A reload keeps everyone who is already playing logged in; pending players were released on disable.
        for (Player online : Bukkit.getOnlinePlayers()) {
            AuthAccount account;
            try {
                account = accounts.find(online.getName()).orElse(null);
            } catch (AuthAccountStore.AccountFileException failure) {
                accountUnavailable(online, failure);
                continue;
            }
            PlayerAuthState state = newState(online.getUniqueId(), online.getName(), addressOf(online), account);
            state.authenticated = true;
            state.onlinePlayer = online;
            states.put(online.getUniqueId(), state);
            connectedNames.put(key(online.getName()), state);
        }
        if (onlineModeServer) {
            plugin.getLogger().info("auth-system: online-mode habilitado; las cuentas con dos métodos obligatorios conservan su verificación manual.");
        }
    }

    @Override
    public void onDisable() {
        if (persistence != null) {
            persistence.drain(Duration.ofSeconds(10));
        }
        for (PlayerAuthState state : List.copyOf(states.values())) {
            Player player = Bukkit.getPlayer(state.playerId);
            if (player != null) {
                removeQrMaps(player, state);
                if (!state.authenticated) {
                    try {
                        releaseFromLimboSync(player, state);
                    } catch (RuntimeException ex) {
                        plugin.getLogger().log(Level.SEVERE, "Could not restore " + player.getName(), ex);
                    }
                    player.kick(Component.text("El sistema de login se reinició. Volvé a entrar.", NamedTextColor.YELLOW));
                }
            }
        }
        // The module manager closes the scope it handed to onEnable(scope); only a self-created one is closed here.
        RuntimeRegistrationScope owned = compatibilityScope;
        compatibilityScope = null;
        if (owned != null) {
            owned.close();
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Connection hooks (called by AuthListener)

    /** Async: rejects locked addresses, name-case impostors and duplicate logins before anything loads. */
    String preLoginRejection(String name, InetAddress address) {
        long now = System.currentTimeMillis();
        String addressKey = secret.addressKey(address);
        if (!limiter.allowConnection(addressKey, now)) {
            return retryMessage(10_000L);
        }
        long lock = Math.max(limiter.lockRemainingMillis(addressKey, now),
            limiter.accountLockRemainingMillis(key(name), now));
        if (lock > 0) {
            return retryMessage(lock);
        }
        Optional<AuthAccount> account;
        try {
            account = accounts.find(name);
        } catch (AuthAccountStore.AccountFileException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not read authentication account", failure);
            return "No se pudo cargar la cuenta. Avisá al staff.";
        }
        if (account.isPresent() && !account.get().name().equals(name)) {
            return "No se pudo iniciar sesión con ese nombre.";
        }
        PlayerAuthState connected = connectedNames.get(key(name));
        if (connected != null && connected.authenticated) {
            return "Esa cuenta ya está conectada.";
        }
        return null;
    }

    /** Async, during configuration: decides automatic logins and bounces premium accounts to the verifier. */
    void configure(PlayerConfigurationConnection connection) {
        RuntimeRegistrationScope owner = scope;
        var profile = connection.getProfile();
        UUID playerId = profile.getId();
        String name = profile.getName();
        if (playerId == null || name == null || !active(owner) || states.containsKey(playerId)) {
            return;
        }
        ConnectionKey key = new ConnectionKey(playerId, connection.getAddress(), connection.getClientAddress().getAddress());
        if (key.address() == null || !(key.remote() instanceof InetSocketAddress remote) || remote.getPort() <= 0) {
            return;
        }
        AuthAccount account = accounts.find(name).orElse(null);
        long revision = revision(account);
        if (account != null && account.requireTwoFactors()) {
            return;
        }
        if (onlineModeServer) {
            preAuthorize(owner, key, connection, name, account, revision, AuthMethod.PREMIUM, null);
            return;
        }
        if (settings.bedrockAutoLogin() && floodgate.verifies(playerId, name)) {
            preAuthorize(owner, key, connection, name, account, revision, AuthMethod.BEDROCK, null);
            return;
        }
        if (!premiumActive() || platforms.apply(playerId) == ClientPlatform.BEDROCK) {
            return;
        }
        boolean newPremium = account == null && premiumGate.newPlayerPending(name);
        if (premiumGate.wantsVerification(account) || newPremium) {
            byte[] cookie = connection.isTransferred() ? readCookie(connection) : null;
            if (!active(owner)) {
                return;
            }
            Optional<PremiumTicket> ticket = premiumGate.redeem(name, key.address(), cookie);
            if (ticket.isPresent()) {
                preAuthorize(owner, key, connection, name, account, revision, AuthMethod.PREMIUM,
                    ticket.get().premiumId());
                return;
            }
            if (premiumGate.markBounce(name)) {
                bounce(connection);
            }
        } else if (account == null && settings.premium().autoDetectNewPlayers()
            && premiumGate.markBounce(name) && profileExists(name) && active(owner)) {
            premiumGate.markNewPlayer(name);
            bounce(connection);
        }
    }

    /** Async: unauthenticated players spawn in limbo instead of their real location. */
    Location spawnLocation(PlayerConfigurationConnection connection, Location original) {
        RuntimeRegistrationScope owner = scope;
        UUID playerId = connection.getProfile().getId();
        String name = connection.getProfile().getName();
        if (!active(owner) || playerId == null || name == null || states.containsKey(playerId)) {
            return original;
        }
        ConnectionKey key = new ConnectionKey(playerId, connection.getAddress(), connection.getClientAddress().getAddress());
        if (active(owner) && original != null && original.getWorld() != null && !original.getWorld().equals(limbo)) {
            originalSpawns.put(key, new OriginalSpawn(connection, original, System.currentTimeMillis() + PREAUTH_MILLIS));
        }
        return limboSpawn.clone();
    }

    /** Main thread, lowest priority join. */
    void join(Player player, Component joinMessage, java.util.function.Consumer<Component> setJoinMessage) {
        UUID playerId = player.getUniqueId();
        AuthAccount account;
        try {
            account = accounts.find(player.getName()).orElse(null);
        } catch (AuthAccountStore.AccountFileException failure) {
            setJoinMessage.accept(null);
            accountUnavailable(player, failure);
            return;
        }
        PlayerAuthState state = newState(playerId, player.getName(), addressOf(player), account);
        var connection = player.getConnection();
        ConnectionKey key = new ConnectionKey(playerId, connection.getAddress(), connection.getClientAddress().getAddress());
        state.onlinePlayer = player;
        if (connectedNames.putIfAbsent(AuthModule.key(state.name), state) != null) {
            setJoinMessage.accept(null);
            player.kick(Component.text("Esa cuenta ya está conectada.", NamedTextColor.RED));
            return;
        }
        if (states.putIfAbsent(playerId, state) != null) {
            connectedNames.remove(AuthModule.key(state.name), state);
            setJoinMessage.accept(null);
            player.kick(Component.text("Esa cuenta ya está conectada.", NamedTextColor.RED));
            return;
        }
        String acknowledgedRevision = player.getPersistentDataContainer().get(restoredStashKey, PersistentDataType.STRING);
        for (PlayerAuthState other : states.values()) {
            Player otherPlayer = Bukkit.getPlayer(other.playerId);
            if (!other.authenticated && otherPlayer != null && otherPlayer != player) {
                player.unlistPlayer(otherPlayer);
                otherPlayer.unlistPlayer(player);
            }
        }
        PreAuth pre = preAuthorized.remove(key);
        OriginalSpawn spawn = originalSpawns.remove(key);
        Location original = spawn == null || !spawn.connection().isConnected() ? null : spawn.location();
        state.returnLocation = original;
        boolean autoLogin = pre != null && pre.valid(player.getName(), account, System.currentTimeMillis())
            && (pre.method() != AuthMethod.BEDROCK || floodgate.verifies(playerId, player.getName()))
            && finishPremium(player, state, pre);
        if (autoLogin) {
            state.verifiedInitialIdentity = true;
            state.busy = true;
            boolean inLimboNow = player.getWorld().equals(limbo);
            persistence.submit(playerId, () -> {
                if (acknowledgedRevision != null) {
                    stash.retireRestored(playerId, acknowledgedRevision);
                }
                return stash.readRaw(playerId);
            }).whenCompleteAsync((existing, error) -> applyIfCurrent(state, states.get(playerId), player.isOnline(), current -> {
                current.busy = false;
                if (error != null) {
                    handleInventoryRecoveryFailure(player, runtimeFailure(error));
                    return;
                }
                player.getPersistentDataContainer().remove(restoredStashKey);
                current.cachedStash = existing.map(stash::decodeRaw).orElse(null);
                if (existing.isPresent()) {
                    current.limboStashed = true;
                }
                boolean leftover = existing.isPresent() || inLimboNow || player.getWorld().equals(limbo);
                completeLogin(player, current, pre.method(), leftover);
            }), mainThread);
            return;
        }
        state.deferredJoinMessage = joinMessage;
        setJoinMessage.accept(null);
        Location returnLocation = original;
        if (returnLocation == null && !player.getWorld().equals(limbo)) {
            returnLocation = player.getLocation();
        }
        InventoryStash.RawStash candidate;
        try {
            ItemStack[] contents = InventoryCore.snapshot(player);
            for (int slot = 0; slot < contents.length; slot++) {
                if (contents[slot] == null) {
                    contents[slot] = ItemStack.empty();
                }
            }
            candidate = stash.encode(contents, returnLocation);
        } catch (RuntimeException ex) {
            handleInventoryRecoveryFailure(player, ex);
            return;
        }
        prepareLimboShell(player, state);
        state.busy = true;
        persistence.submit(playerId, () -> {
            if (acknowledgedRevision != null) {
                stash.retireRestored(playerId, acknowledgedRevision);
            }
            Optional<InventoryStash.RawStash> existing = stash.readRaw(playerId);
            if (existing.isPresent()) {
                return new PreparedJoin(existing.get(), false);
            }
            stash.writeRaw(playerId, candidate);
            return new PreparedJoin(candidate, true);
        }).whenCompleteAsync((prepared, error) -> {
            PlayerAuthState actual = states.get(playerId);
            if (error != null) {
                if (player.isOnline() && actual == state) {
                    state.busy = false;
                    handleInventoryRecoveryFailure(player, runtimeFailure(error));
                }
                return;
            }
            if (!player.isOnline() || actual != state) {
                if (prepared.wroteNew()) {
                    // Disconnect happened before live inventory was cleared; Paper kept it, so drop the unused stash.
                    persistence.run(playerId, () -> stash.retireRestored(playerId, prepared.raw().revision()));
                }
                return;
            }
            player.getPersistentDataContainer().remove(restoredStashKey);
            state.cachedStash = stash.decodeRaw(prepared.raw());
            state.limboStashed = true;
            state.busy = false;
            InventoryCore.clear(player);
            player.closeInventory();
            greet(player, state);
        }, mainThread);
    }

    private boolean finishPremium(Player player, PlayerAuthState state, PreAuth pre) {
        if (pre.method() != AuthMethod.PREMIUM || onlineModeServer) {
            return true;
        }
        AuthAccount account = state.account;
        if (!premiumActive() || pre.premiumId() == null) {
            return false;
        }
        if (account == null) {
            if (!premiumGate.newPlayerPending(state.name)) {
                return false;
            }
            account = new AuthAccount(state.name, System.currentTimeMillis());
            account.premium(true, pre.premiumId());
            if (!accounts.create(account)) {
                return false;
            }
            state.account = account;
            premiumGate.invalidate(state.name);
            return true;
        }
        if (!premiumGate.wantsVerification(account)
            || account.premiumId() != null && !account.premiumId().equals(pre.premiumId())) {
            return false;
        }
        if (!account.premium() || account.premiumId() == null) {
            account.premium(true, pre.premiumId());
            securityChanged(player, state, "premium");
            player.sendMessage(PREFIX + "§a¡Modo premium activado!");
        }
        return true;
    }

    void quit(Player player) {
        PlayerAuthState state = states.get(player.getUniqueId());
        if (state == null || state.onlinePlayer != player || !states.remove(player.getUniqueId(), state)) {
            return;
        }
        connectedNames.remove(key(state.name), state);
        removeQrMaps(player, state);
        if (state.discordRequestId != null) {
            discordRequests.remove(state.discordRequestId);
        }
        if (state.authenticated) {
            return;
        }
        try {
            releaseFromLimboOnQuit(player, state);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not restore inventory for " + player.getName(), ex);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Login methods (called by commands, menus, channels)

    void register(Player player, String password, String confirmation) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy) {
            return;
        }
        if (state.registered()) {
            player.sendMessage(PREFIX + "§cYa estás registrado. Usá §f/login <contraseña>§c.");
            return;
        }
        if (!password.equals(confirmation)) {
            player.sendMessage(PREFIX + "§cLas contraseñas no coinciden.");
            return;
        }
        String rejection = passwordRejection(player.getName(), password);
        if (rejection != null) {
            player.sendMessage(PREFIX + "§c" + rejection);
            return;
        }
        if (!limiter.allowRegistration(state.addressKey, System.currentTimeMillis())) {
            player.sendMessage(PREFIX + "§cEsperá unos segundos antes de intentar registrarte de nuevo.");
            return;
        }
        state.busy = true;
        async(player, state, registrationExecutor, () -> {
            PasswordHasher.HashedSecret hash = hasher.hash(password);
            sync(player, state, current -> {
                if (current.registered()) {
                    current.busy = false;
                    return;
                }
                AuthAccount account = new AuthAccount(player.getName(), System.currentTimeMillis());
                account.password(hash);
                accounts.createAsync(account, persistence).whenCompleteAsync((created, error) ->
                    applyIfCurrent(current, states.get(player.getUniqueId()), player.isOnline(), live -> {
                        live.busy = false;
                        if (error != null) {
                            accountUnavailable(player, new AuthAccountStore.AccountFileException(
                                "Could not create auth account " + account.key(), runtimeFailure(error)));
                            return;
                        }
                        if (!Boolean.TRUE.equals(created)) {
                            player.kick(Component.text("La cuenta cambió. Volvé a entrar.", NamedTextColor.RED));
                            return;
                        }
                        live.account = account;
                        live.progress = new LoginProgress(false);
                        player.sendMessage(PREFIX + "§a¡Cuenta registrada!");
                        completeLogin(player, live, AuthMethod.PASSWORD, true);
                        player.sendMessage(Component.text("» Protegé tu cuenta con ", NamedTextColor.GRAY)
                            .append(command("/auth", "/auth", "Ver métodos: app autenticadora, Discord, PGP, patrón...")));
                    }), mainThread);
            });
        });
    }

    /** {@code /login <secret>}: Discord code, authenticator code, recovery code or password, in that order. */
    void loginWithSecret(Player player, String input) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy) {
            return;
        }
        if (!state.registered()) {
            player.sendMessage(PREFIX + "§cNo estás registrado. Usá §f/register <contraseña> <contraseña>§c.");
            return;
        }
        AuthAccount account = state.account;
        long now = System.currentTimeMillis();
        if (state.discordCode != null && now <= state.discordExpiresAt
            && java.security.MessageDigest.isEqual(state.discordCode.getBytes(StandardCharsets.US_ASCII),
                input.getBytes(StandardCharsets.US_ASCII))) {
            succeed(player, state, AuthMethod.DISCORD);
            return;
        }
        if (account.totpSecret() != null && !state.progress.satisfied(AuthMethod.TOTP)) {
            var step = Totp.verify(account.totpSecret(), input, now / 1000L, settings.totpWindow(),
                account.totpLastStep());
            if (step.isPresent()) {
                account.totpLastStep(step.getAsLong());
                saveAccountAsync(account);
                succeed(player, state, AuthMethod.TOTP);
                return;
            }
        }
        if (RecoveryCodes.looksLikeCode(input) && account.consumeRecoveryDigest(RecoveryCodes.digest(input))) {
            saveAccountAsync(account);
            player.sendMessage(PREFIX + "§eUsaste un código de recuperación. Te quedan §f"
                + account.recoveryDigests().size() + "§e.");
            succeed(player, state, AuthMethod.RECOVERY_CODE);
            return;
        }
        if (account.password() == null || state.progress.satisfied(AuthMethod.PASSWORD)) {
            fail(player, state, "Código incorrecto o vencido.");
            return;
        }
        state.busy = true;
        PasswordHasher.HashedSecret stored = account.password();
        async(player, state, () -> {
            boolean valid = PasswordHasher.verify(input, stored);
            sync(player, state, current -> {
                current.busy = false;
                if (valid) {
                    succeed(player, current, AuthMethod.PASSWORD);
                } else {
                    fail(player, current, "Contraseña o código incorrecto.");
                }
            });
        });
    }

    void openPatternLogin(Player player) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy || !requireRegistered(player, state)) {
            return;
        }
        if (!settings.patternEnabled() || state.account.pattern() == null) {
            player.sendMessage(PREFIX + "§cTu cuenta no tiene patrón. Configuralo después con §f/auth patron§c.");
            return;
        }
        player.openInventory(new PatternMenu("Desbloqueá con tu patrón", sequence -> {
            player.closeInventory();
            PlayerAuthState current = pending(player);
            if (current == null || current.busy) {
                return;
            }
            current.busy = true;
            PasswordHasher.HashedSecret stored = current.account.pattern();
            async(player, current, () -> {
                boolean valid = PasswordHasher.verify(PatternMenu.secretOf(sequence), stored);
                sync(player, current, latest -> {
                    latest.busy = false;
                    if (valid) {
                        succeed(player, latest, AuthMethod.PATTERN);
                    } else {
                        fail(player, latest, "Patrón incorrecto.");
                    }
                });
            });
        }).getInventory());
    }

    void startDiscordLogin(Player player, boolean manual) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy || !requireRegistered(player, state)) {
            return;
        }
        Optional<Long> discordId = linkedDiscord(state);
        DiscordGateway gateway = discordGateway();
        if (discordId.isEmpty() || gateway == null) {
            if (manual) {
                player.sendMessage(PREFIX + "§cTu cuenta no tiene Discord vinculado o el bot no está disponible.");
            }
            return;
        }
        long now = System.currentTimeMillis();
        long cooldown = manual ? 15_000L : settings.discordPromptCooldownMillis();
        Long last = lastDiscordPromptByName.get(key(state.name));
        if (last != null && now - last < cooldown) {
            if (manual) {
                player.sendMessage(PREFIX + "§eYa te mandamos un mensaje por Discord. Esperá unos segundos.");
            }
            return;
        }
        lastDiscordPromptByName.put(key(state.name), now);
        if (state.discordRequestId != null) {
            discordRequests.remove(state.discordRequestId);
        }
        state.discordRequestId = HexFormat.of().formatHex(randomBytes(8));
        state.discordCode = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        state.discordExpiresAt = now + REQUEST_MILLIS;
        discordRequests.put(state.discordRequestId, state);
        String message = "🔐 **Intento de ingreso a BigCasares**\n"
            + "Cuenta: `" + state.name + "`\n"
            + "Desde: `" + maskAddress(state.address) + "`\n"
            + "Código: **" + state.discordCode + "** (escribilo con `/login " + state.discordCode + "`)\n"
            + "O tocá un botón. Vence <t:" + (state.discordExpiresAt / 1000L) + ":R>.";
        if (gateway.sendLoginApproval(discordId.get(), state.discordRequestId, message)) {
            player.sendMessage(PREFIX + "§9Te mandamos un mensaje privado en Discord: §faprobá el ingreso §9o escribí "
                + "§f/login <código>§9.");
        } else if (manual) {
            player.sendMessage(PREFIX + "§cEl bot de Discord no está conectado ahora.");
        }
    }

    void startPgp(Player player) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy) {
            return;
        }
        if (!settings.pgpEnabled()) {
            player.sendMessage(PREFIX + "§cEl inicio con PGP está desactivado.");
            return;
        }
        if (state.pendingRegistrationKey == null && (!state.registered() || state.account.pgpKeyRing() == null)) {
            player.sendMessage(PREFIX + "§cTu cuenta no tiene una clave PGP. Registrala con §f/register pgp <clave>§c "
                + "o, ya dentro, con §f/auth pgp§c.");
            return;
        }
        showPgpChallenge(player, state, "/login pgp ");
    }

    private void showPgpChallenge(Player player, PlayerAuthState state, String prompt) {
        String challenge = challengeFor(state);
        String command = "printf '%s' '" + challenge + "' | gpg --detach-sign | base64 -w0";
        player.sendMessage(Component.text("Firmá este desafío con tu clave PGP:", NamedTextColor.LIGHT_PURPLE));
        player.sendMessage(Component.text("  " + challenge, NamedTextColor.WHITE)
            .clickEvent(ClickEvent.copyToClipboard(challenge))
            .hoverEvent(HoverEvent.showText(Component.text("Copiar desafío"))));
        player.sendMessage(Component.text("  [Copiar comando de gpg]", NamedTextColor.AQUA, TextDecoration.BOLD)
            .clickEvent(ClickEvent.copyToClipboard(command))
            .hoverEvent(HoverEvent.showText(Component.text(command))));
        player.sendMessage(Component.text("Después pegá la salida con ", NamedTextColor.GRAY)
            .append(Component.text(prompt + "<firma>", NamedTextColor.WHITE)
                .clickEvent(ClickEvent.suggestCommand(prompt)))
            .append(Component.text(". Si no entra en el chat, mandala en partes terminadas en ", NamedTextColor.GRAY))
            .append(Component.text("+", NamedTextColor.WHITE))
            .append(Component.text(".", NamedTextColor.GRAY)));
    }

    /** Chat submission of a (possibly chunked) detached signature. */
    void submitPgpChunk(Player player, String chunk) {
        PlayerAuthState state = pending(player);
        if (state != null && !state.busy && settings.pgpEnabled()) {
            submitPgpChunk(player, state, chunk);
        }
    }

    private void submitPgpChunk(Player player, PlayerAuthState state, String chunk) {
        String text = appendPgpChunk(player, state, state.pgpBuffer, chunk, OpenPgp.MAX_SIGNATURE_BYTES * 2);
        if (text != null) {
            verifyPgp(player, state, () -> OpenPgp.decodeSignature(text));
        }
    }

    void verifyPgp(Player player, PlayerAuthState state, byte[] signature) {
        verifyPgp(player, state, () -> signature);
    }

    private void verifyPgp(Player player, PlayerAuthState state, PgpOperation<byte[]> signature) {
        if (state.busy || !settings.pgpEnabled()) {
            return;
        }
        String challenge = state.pgpChallenge;
        if (challenge == null || System.currentTimeMillis() > state.pgpChallengeExpiresAt) {
            fail(player, state, "Pedí un desafío PGP nuevo.");
            return;
        }
        OpenPgp.KeyRing cached = state.pendingRegistrationKey != null ? state.pendingRegistrationKey : state.parsedPgpKey;
        byte[] encoded = state.account == null ? null : state.account.pgpKeyRing();
        if (cached == null && encoded == null) {
            fail(player, state, "Tu cuenta no tiene una clave PGP.");
            return;
        }
        pgpAsync(player, state, () -> {
            OpenPgp.KeyRing ring = cached != null ? cached : OpenPgp.parseKeyRing(encoded);
            List<byte[]> candidates = List.of(challenge.getBytes(StandardCharsets.UTF_8),
                (challenge + "\n").getBytes(StandardCharsets.UTF_8), (challenge + "\r\n").getBytes(StandardCharsets.UTF_8));
            if (OpenPgp.verifyDetached(ring, signature.run(), candidates).isEmpty()) {
                throw new OpenPgp.PgpException("La firma no corresponde al desafío.");
            }
            return ring;
        }, (current, ring) -> {
            if (!challenge.equals(current.pgpChallenge) || System.currentTimeMillis() > current.pgpChallengeExpiresAt) {
                return;
            }
            current.pgpChallenge = null;
            current.parsedPgpKey = ring;
            if (current.authenticated) {
                grantSecurityProof(player, current);
                return;
            }
            if (current.pendingRegistrationKey != null && !current.registered()) {
                AuthAccount account = new AuthAccount(player.getName(), System.currentTimeMillis());
                account.pgpKey(ring.encoded(), ring.primaryFingerprint());
                if (!createAccount(player, account)) {
                    return;
                }
                current.account = account;
                current.progress = new LoginProgress(false);
                current.pendingRegistrationKey = null;
                player.sendMessage(PREFIX + "§a¡Cuenta registrada con tu clave PGP §f" + ring.shortId() + "§a!");
            }
            succeed(player, current, AuthMethod.PGP);
        });
    }

    void registerPgpChunk(Player player, String chunk) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy || !settings.pgpEnabled()) {
            return;
        }
        if (state.registered()) {
            player.sendMessage(PREFIX + "§cYa estás registrado.");
            return;
        }
        String text = appendPgpChunk(player, state, state.keyBuffer, chunk, OpenPgp.MAX_KEY_RING_BYTES * 2);
        if (text != null) {
            registerPgpKey(player, state, () -> OpenPgp.parseKeyRing(text), () -> startPgp(player));
        }
    }

    void registerPgpKey(Player player, PlayerAuthState state, PgpOperation<OpenPgp.KeyRing> parser, Runnable challenge) {
        if (!state.busy && !state.registered() && settings.pgpEnabled()
            && limiter.allowRegistration(state.addressKey, System.currentTimeMillis())) {
            pgpAsync(player, state, parser, (current, ring) -> {
                current.pendingRegistrationKey = ring;
                current.pgpChallenge = null;
                current.pgpBuffer.setLength(0);
                challenge.run();
            });
        }
    }

    String appendPgpChunk(Player player, PlayerAuthState state, StringBuilder buffer, String chunk, int limit) {
        if (buffer.length() + chunk.length() > limit) {
            buffer.setLength(0);
            fail(player, state, "El mensaje PGP es demasiado grande.");
            return null;
        }
        if (chunk.endsWith("+")) {
            buffer.append(chunk, 0, chunk.length() - 1);
            player.sendMessage(PREFIX + "§7Parte recibida. Mandá la última sin §f+§7.");
            return null;
        }
        buffer.append(chunk);
        String text = buffer.toString();
        buffer.setLength(0);
        return text;
    }

    <T> void pgpAsync(Player player, PlayerAuthState state, PgpOperation<T> work,
                      java.util.function.BiConsumer<PlayerAuthState, T> complete) {
        state.busy = true;
        async(player, state, pgpExecutor, () -> {
            try {
                T result = work.run();
                sync(player, state, current -> {
                    current.busy = false;
                    complete.accept(current, result);
                });
            } catch (OpenPgp.PgpException ex) {
                sync(player, state, current -> {
                    current.busy = false;
                    fail(player, current, ex.getMessage());
                });
            }
        });
    }

    @FunctionalInterface
    interface PgpOperation<T> {
        T run() throws OpenPgp.PgpException;
    }

    void requestFriend(Player player, String friendName) {
        PlayerAuthState state = pending(player);
        if (state == null || state.busy || !requireRegistered(player, state)) {
            return;
        }
        if (!settings.friendsEnabled()) {
            player.sendMessage(PREFIX + "§cLa aprobación por amigos está desactivada.");
            return;
        }
        Player friend = Bukkit.getPlayerExact(friendName);
        PlayerAuthState friendState = friend == null ? null : states.get(friend.getUniqueId());
        // Same answer either way, so the command does not reveal who is trusted.
        player.sendMessage(PREFIX + "§7Si §f" + friendName + "§7 es de confianza y está conectado, recibió tu pedido.");
        if (friendState == null || !friendState.authenticated || !state.account.trusts(friend.getName())) {
            return;
        }
        state.friendApprover = key(friend.getName());
        state.friendExpiresAt = System.currentTimeMillis() + REQUEST_MILLIS;
        friend.sendMessage(Component.text(state.name + " quiere entrar y te eligió como amigo de confianza. ",
                NamedTextColor.LIGHT_PURPLE)
            .append(command("[Aprobar]", "/auth aprobar " + state.name, "Solo si de verdad es " + state.name)
                .color(NamedTextColor.GREEN))
            .append(Component.space())
            .append(command("[Rechazar]", "/auth rechazar " + state.name, "No es esa persona")
                .color(NamedTextColor.RED)));
        friend.playSound(friend.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.4f);
    }

    void answerFriend(Player approver, String targetName, boolean approved) {
        Player target = Bukkit.getPlayerExact(targetName);
        PlayerAuthState state = target == null ? null : states.get(target.getUniqueId());
        if (state == null || state.authenticated || state.busy || !state.account.trusts(approver.getName())
            || !key(approver.getName()).equals(state.friendApprover)
            || System.currentTimeMillis() > state.friendExpiresAt) {
            approver.sendMessage(PREFIX + "§cNo hay ningún pedido pendiente de §f" + targetName + "§c.");
            return;
        }
        state.friendApprover = null;
        if (approved) {
            approver.sendMessage(PREFIX + "§aAprobaste el ingreso de §f" + state.name + "§a.");
            target.sendMessage(PREFIX + "§f" + approver.getName() + "§a aprobó tu ingreso.");
            succeed(target, state, AuthMethod.FRIEND);
        } else {
            approver.sendMessage(PREFIX + "§eRechazaste el ingreso de §f" + state.name + "§e.");
            fail(target, state, approver.getName() + " rechazó tu ingreso.");
        }
    }

    boolean adminForceLogin(Player target) {
        PlayerAuthState state = states.get(target.getUniqueId());
        if (state == null || state.authenticated || state.busy || state.completingLogin) {
            return false;
        }
        succeed(target, state, AuthMethod.ADMIN);
        return state.authenticated || state.completingLogin;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Account settings helpers (called by AuthCommands for authenticated players)

    /** Linking can enable login for legacy accounts that already allowed Discord as a factor. */
    public boolean authorizeDiscordLink(Player player) {
        if (!active(scope)) {
            return true;
        }
        PlayerAuthState state = state(player);
        if (state == null || !state.authenticated) {
            player.sendMessage(PREFIX + "§cPrimero iniciá sesión.");
            return false;
        }
        if (state.account == null || !state.account.discordLogin()) {
            return true;
        }
        if (!requireSecurityProof(player, state)) {
            return false;
        }
        securityChanged(player, state, "discord-link-request");
        return true;
    }

    void confirmSecurity(Player player, PlayerAuthState state, String method, String input) {
        if (state.account == null || state.busy || !allowAttempt(player, state)) {
            return;
        }
        state.securityProofUntil = 0L;
        AuthAccount account = state.account;
        if (method.equals("password") && account.password() != null && !input.isEmpty()) {
            verifyAsync(player, input, account.password(), (current, valid) -> {
                if (valid) {
                    grantSecurityProof(player, current);
                } else {
                    fail(player, current, "La contraseña actual no es correcta.");
                }
            });
        } else if (method.equals("totp") && account.totpSecret() != null && !input.isEmpty()) {
            var step = Totp.verify(account.totpSecret(), input, System.currentTimeMillis() / 1000L,
                settings.totpWindow(), account.totpLastStep());
            if (step.isPresent()) {
                account.totpLastStep(step.getAsLong());
                saveAccountAsync(account);
                grantSecurityProof(player, state);
            } else {
                fail(player, state, "Código incorrecto o vencido.");
            }
        } else if (method.equals("pgp") && settings.pgpEnabled() && account.pgpKeyRing() != null) {
            if (input.isEmpty()) {
                state.pgpChallenge = null;
                state.pgpBuffer.setLength(0);
                showPgpChallenge(player, state, "/auth confirmar pgp ");
            } else {
                submitPgpChunk(player, state, input);
            }
        } else {
            player.sendMessage(PREFIX + "§7Usá /auth confirmar password <actual>, /auth confirmar totp <código>"
                + " o /auth confirmar pgp con un método configurado.");
        }
    }

    private void grantSecurityProof(Player player, PlayerAuthState state) {
        state.securityProofUntil = System.currentTimeMillis() + 120_000L;
        player.sendMessage(PREFIX + "§aIdentidad confirmada para un cambio de seguridad durante dos minutos.");
    }

    boolean requireSecurityProof(Player player, PlayerAuthState state) {
        if (state == null || !state.authenticated || state.busy || !allowAttempt(player, state)) {
            return false;
        }
        return hasSecurityProof(player, state);
    }

    boolean hasSecurityProof(Player player, PlayerAuthState state) {
        if (state.securityProofUntil <= System.currentTimeMillis()) {
            player.sendMessage(PREFIX + "§7Confirmá tu identidad con §f/auth confirmar§7 antes de cambiar la seguridad.");
            return false;
        }
        return true;
    }

    void securityChanged(Player player, PlayerAuthState state, String action) {
        invalidateCredentials(state.account);
        state.securityProofUntil = 0L;
        state.pendingTotpSecret = null;
        state.pendingPattern = null;
        state.keyBuffer.setLength(0);
        state.pgpBuffer.setLength(0);
        state.pgpChallenge = null;
        state.parsedPgpKey = null;
        removeQrMaps(player);
        saveAccountAsync(state.account);
        audit(player.getName(), action, state.account.name());
    }

    void invalidateCredentials(AuthAccount account) {
        account.credentialsChanged();
        premiumGate.invalidate(account.name());
        preAuthorized.values().removeIf(pre -> pre.account() == account);
        for (PlayerAuthState state : states.values()) {
            if (state.account == account) {
                state.securityProofUntil = 0L;
            }
        }
    }

    void audit(String actor, String action, String target) {
        String safeActor = actor.replaceAll("[^\\p{L}\\p{N}_.-]", "_");
        String safeTarget = target.replaceAll("[^\\p{L}\\p{N}_.-]", "_");
        plugin.getLogger().info(() -> "auth-security " + action + " actor=" + safeActor + " target=" + safeTarget);
        if (plugin instanceof BigCasares bigCasares && bigCasares.getModerationModule() != null) {
            bigCasares.getModerationModule().audit().publish(new AuditEvent(null, AuditSeverity.INFO, "auth-security",
                action, Optional.empty(), safeActor, "", Map.of("target", safeTarget)));
        }
    }

    void hashAsync(Player player, String secretValue, java.util.function.BiConsumer<PlayerAuthState,
        PasswordHasher.HashedSecret> onHashed) {
        PlayerAuthState state = states.get(player.getUniqueId());
        if (state == null || state.busy) {
            return;
        }
        state.busy = true;
        async(player, state, () -> {
            PasswordHasher.HashedSecret hash = hasher.hash(secretValue);
            sync(player, state, current -> {
                current.busy = false;
                onHashed.accept(current, hash);
            });
        });
    }

    void verifyAsync(Player player, String secretValue, PasswordHasher.HashedSecret stored,
                     java.util.function.BiConsumer<PlayerAuthState, Boolean> onVerified) {
        PlayerAuthState state = states.get(player.getUniqueId());
        if (state == null || state.busy) {
            return;
        }
        state.busy = true;
        async(player, state, () -> {
            boolean valid = PasswordHasher.verify(secretValue, stored);
            sync(player, state, current -> {
                current.busy = false;
                onVerified.accept(current, valid);
            });
        });
    }

    String passwordRejection(String playerName, String password) {
        if (RESERVED_PASSWORDS.contains(password.toLowerCase(Locale.ROOT))) {
            return "Esa palabra está reservada para otros métodos de login.";
        }
        return PasswordHasher.rejectionReason(password, playerName, settings.passwordMinLength());
    }

    /** Gives a map with the authenticator QR code; returns {@code false} when the inventory is full. */
    boolean giveQrMap(Player player, String text) {
        QrCode code = QrCode.encodeText(text);
        if (QrMapRenderer.scale(code) < 1) {
            return false;
        }
        int slot = InventoryCore.firstEmpty(player);
        if (slot < 0) {
            return false;
        }
        MapView view = Bukkit.createMap(player.getWorld());
        view.getRenderers().forEach(view::removeRenderer);
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setLocked(true);
        view.addRenderer(new QrMapRenderer(code, player.getUniqueId()));
        states.get(player.getUniqueId()).qrView = view;
        ItemStack map = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) map.getItemMeta();
        meta.setMapView(view);
        meta.displayName(Component.text("Escaneá con tu app autenticadora", NamedTextColor.LIGHT_PURPLE)
            .decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(AuthSensitiveItems.QR_MAP, PersistentDataType.BYTE, (byte) 1);
        map.setItemMeta(meta);
        InventoryCore.setItem(player, slot, map);
        InventoryCore.setHeldItemSlot(player, slot < 9 ? slot : InventoryCore.heldItemSlot(player));
        return true;
    }

    boolean isQrMap(ItemStack item) {
        return AuthSensitiveItems.isQrMap(item);
    }

    void removeQrMaps(Player player) {
        removeQrMaps(player, states.get(player.getUniqueId()));
    }

    private void removeQrMaps(Player player, PlayerAuthState state) {
        if (state != null && state.qrView != null) {
            MapView view = state.qrView;
            view.getRenderers().forEach(view::removeRenderer);
            state.qrView = null;
        }
        if (isQrMap(InventoryCore.cursor(player))) {
            InventoryCore.setCursor(player, null);
        }
        for (int slot = 0; slot < InventoryCore.size(player); slot++) {
            if (isQrMap(InventoryCore.getItem(player, slot))) {
                InventoryCore.setItem(player, slot, null);
            }
        }
    }

    /** Sends a premium-verification bounce for an authenticated player running {@code /premium}. */
    boolean beginPremiumOptIn(Player player) {
        if (!premiumActive()) {
            return false;
        }
        premiumGate.beginOptIn(player.getName());
        premiumGate.markBounce(player.getName());
        InetSocketAddress virtualHost = player.getVirtualHost();
        String host = settings.premium().publicHost().isBlank()
            ? (virtualHost == null ? "" : virtualHost.getHostString())
            : settings.premium().publicHost();
        if (host.isBlank()) {
            return false;
        }
        player.transfer(host, settings.premium().publicPort());
        return true;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Accessors for listener, commands and channel

    PlayerAuthState state(Player player) {
        return states.get(player.getUniqueId());
    }

    public boolean isPending(Player player) {
        PlayerAuthState state = states.get(player.getUniqueId());
        return state != null && !state.authenticated;
    }

    boolean allowsTeleport(Player player) {
        PlayerAuthState state = states.get(player.getUniqueId());
        return state == null || state.authenticated || state.allowTeleport;
    }

    boolean isLimboReleased(Player player) {
        PlayerAuthState state = states.get(player.getUniqueId());
        return state != null && !state.authenticated && state.limboReleased;
    }

    AuthSettings settings() {
        return settings;
    }

    AuthAccountStore accounts() {
        return accounts;
    }

    SecureRandom random() {
        return random;
    }

    World limbo() {
        return limbo;
    }

    Location limboSpawn() {
        return limboSpawn.clone();
    }

    JavaPlugin plugin() {
        return plugin;
    }

    boolean premiumActive() {
        return settings.premium().enabled() && verifier != null && !onlineModeServer;
    }

    Optional<Long> linkedDiscord(PlayerAuthState state) {
        if (!settings.discordEnabled() || state.account == null || !state.account.discordLogin()) {
            return Optional.empty();
        }
        return discordLink(state);
    }

    Optional<Long> discordLink(PlayerAuthState state) {
        DiscordIntegrationModule module = discord.get();
        if (!settings.discordEnabled() || module == null || module.linkService() == null) {
            return Optional.empty();
        }
        return module.linkService().getDiscordId(state.playerId);
    }

    String challengeFor(PlayerAuthState state) {
        if (state.pgpChallenge == null || System.currentTimeMillis() > state.pgpChallengeExpiresAt) {
            state.pgpChallenge = "bigcasares:" + HexFormat.of().formatHex(randomBytes(24));
            state.pgpChallengeExpiresAt = System.currentTimeMillis() + CHALLENGE_MILLIS;
        }
        return state.pgpChallenge;
    }

    boolean forgetAccount(String name) {
        if (!accounts.delete(name)) {
            return false;
        }
        premiumGate.invalidate(name);
        preAuthorized.values().removeIf(pre -> pre.name().equalsIgnoreCase(name));
        PlayerAuthState state = connectedNames.get(key(name));
        if (state != null) {
            if (state.account != null) {
                state.account.credentialsChanged();
            }
            state.onlinePlayer.kick(Component.text("La cuenta cambió. Volvé a entrar.", NamedTextColor.RED));
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Internals

    private void succeed(Player player, PlayerAuthState state, AuthMethod method) {
        if (state.authenticated) {
            return;
        }
        if (!state.progress.satisfy(method)) {
            player.sendMessage(PREFIX + "§a✔ " + method.displayName() + "§7. Tu cuenta pide §fdos métodos§7: "
                + "completá otro distinto.");
            listMethods(player, state);
            return;
        }
        completeLogin(player, state, method, true);
    }

    void fail(Player player, PlayerAuthState state, String reason) {
        long now = System.currentTimeMillis();
        limiter.recordAccountFailure(key(state.name), now);
        boolean locked = limiter.recordFailure(state.addressKey, now);
        if (state.authenticated) {
            state.securityProofUntil = 0L;
            player.sendMessage(PREFIX + "§c" + reason);
            return;
        }
        state.failures++;
        if (locked || state.failures >= settings.maxAttemptsPerJoin()) {
            player.kick(Component.text(reason + "\nDemasiados intentos fallidos.", NamedTextColor.RED));
            return;
        }
        player.sendMessage(PREFIX + "§c" + reason + " §8(" + state.failures + "/" + settings.maxAttemptsPerJoin()
            + ")");
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
    }

    private void completeLogin(Player player, PlayerAuthState state, AuthMethod method, boolean fromLimbo) {
        if (state.authenticated || state.completingLogin) {
            return;
        }
        state.completingLogin = true;
        if (fromLimbo && !state.limboReleased) {
            try {
                releaseFromLimboAsync(player, state, () -> finishCompleteLogin(player, state, method, true));
            } catch (RuntimeException ex) {
                state.completingLogin = false;
                state.busy = false;
                handleInventoryRecoveryFailure(player, ex);
            }
            return;
        }
        finishCompleteLogin(player, state, method, fromLimbo);
    }

    private void finishCompleteLogin(Player player, PlayerAuthState state, AuthMethod method, boolean fromLimbo) {
        state.authenticated = true;
        state.busy = false;
        state.completingLogin = false;
        state.pgpChallenge = null;
        if (state.discordRequestId != null) {
            discordRequests.remove(state.discordRequestId);
            state.clearDiscord();
        }
        if (!method.automatic()) {
            limiter.recordAccountSuccess(key(state.name));
        }
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof PatternMenu) {
            player.closeInventory();
        }
        if (fromLimbo) {
            restorePlayerList(player);
        }
        if (state.account != null) {
            state.account.recordLogin(state.addressKey, System.currentTimeMillis());
            saveAccountAsync(state.account);
        }
        if (fromLimbo) {
            Bukkit.getPluginManager().callEvent(new AuthReadyEvent(player));
        }
        if (state.deferredJoinMessage != null) {
            Bukkit.getServer().sendMessage(state.deferredJoinMessage);
            state.deferredJoinMessage = null;
        }
        player.updateCommands();
        AuthPluginChannel.sendResult(this, player, true, "ok");
        player.showTitle(Title.title(
            Component.text("¡Bienvenido!", NamedTextColor.GREEN),
            Component.text(method.automatic() ? "Ingreso automático: " + method.displayName()
                : "Sesión iniciada", NamedTextColor.GRAY),
            Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(400))));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        if (method.automatic()) {
            player.sendMessage(PREFIX + "§aIngreso automático §7(" + method.displayName() + ").");
        }
        if (state.account == null) {
            player.sendMessage(PREFIX + "§eTu nombre no está protegido. Registrate con §f/register <contraseña> "
                + "<contraseña>§e la próxima vez que entres, o usá §f/auth password <nueva>§e ahora.");
        }
    }

    private void prepareLimboShell(Player player, PlayerAuthState state) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other != player) {
                other.unlistPlayer(player);
                player.unlistPlayer(other);
            }
        }
        if (!player.getWorld().equals(limbo)) {
            teleportOwned(player, state, limboSpawn);
        }
        player.setFallDistance(0f);
    }

    private Location limboReturnLocation(InventoryStash.Stashed stashed, PlayerAuthState state) {
        Location target = stashed != null && stashed.location() != null ? stashed.location() : state.returnLocation;
        if (target == null || target.getWorld() == null || target.getWorld().equals(limbo)) {
            World main = Bukkit.getWorlds().getFirst();
            target = main.getSpawnLocation();
        }
        return target;
    }

    private void releaseFromLimboAsync(Player player, PlayerAuthState state, Runnable onConfirmed) {
        if (state.limboReleased) {
            onConfirmed.run();
            return;
        }
        InventoryStash.Stashed snapshot = state.cachedStash;
        Location target = limboReturnLocation(snapshot, state);
        if (player.getWorld().equals(limbo) && !teleportOwned(player, state, target)) {
            throw new IllegalStateException("Could not return player from authentication limbo");
        }
        if (snapshot == null) {
            removeQrMaps(player, state);
            state.limboReleased = true;
            onConfirmed.run();
            return;
        }
        var playerData = player.getPersistentDataContainer();
        String restoredRevision = playerData.get(restoredStashKey, PersistentDataType.STRING);
        boolean restoreNeeded = !snapshot.revision().equals(restoredRevision);
        if (restoreNeeded) {
            // A player file can still contain the original inventory after an interrupted stash.
            InventoryCore.restore(player, snapshot.items());
            playerData.set(restoredStashKey, PersistentDataType.STRING, snapshot.revision());
        }
        removeQrMaps(player, state);
        state.limboReleased = true;
        if (!restoreNeeded) {
            onConfirmed.run();
            return;
        }
        state.busy = true;
        PlayerDataCheckpoint.PendingSave pending = PlayerDataCheckpoint.prepareSave(
            player,
            restoreCheckpointKey,
            UUID.randomUUID().toString()
        );
        PlayerDataCheckpoint.confirmAsync(pending, persistence).whenCompleteAsync((ignored, error) -> {
            PlayerAuthState actual = states.get(player.getUniqueId());
            if (!player.isOnline() || actual != state) {
                return;
            }
            if (error != null) {
                state.completingLogin = false;
                state.busy = false;
                handleInventoryRecoveryFailure(player, runtimeFailure(error));
                return;
            }
            onConfirmed.run();
        }, mainThread);
    }

    /** Restores location and inventory in RAM on disconnect without blocking the server thread on disk I/O. */
    private void releaseFromLimboOnQuit(Player player, PlayerAuthState state) {
        if (state.limboReleased) {
            return;
        }
        InventoryStash.Stashed snapshot = state.cachedStash;
        Location target = limboReturnLocation(snapshot, state);
        if (player.getWorld().equals(limbo) && !teleportOwned(player, state, target)) {
            throw new IllegalStateException("Could not return player from authentication limbo");
        }
        if (state.limboStashed && snapshot != null) {
            var playerData = player.getPersistentDataContainer();
            String restoredRevision = playerData.get(restoredStashKey, PersistentDataType.STRING);
            if (!snapshot.revision().equals(restoredRevision)) {
                InventoryCore.restore(player, snapshot.items());
                playerData.set(restoredStashKey, PersistentDataType.STRING, snapshot.revision());
            }
        }
        removeQrMaps(player, state);
        state.limboReleased = true;
    }

    /** Synchronous shutdown fallback used only during module disable after background persistence drains. */
    private void releaseFromLimboSync(Player player, PlayerAuthState state) {
        if (state.limboReleased) {
            return;
        }
        Optional<InventoryStash.Stashed> stashed = state.cachedStash != null
            ? Optional.of(state.cachedStash)
            : stash.read(player.getUniqueId());
        Location target = limboReturnLocation(stashed.orElse(null), state);
        if (player.getWorld().equals(limbo) && !teleportOwned(player, state, target)) {
            throw new IllegalStateException("Could not return player from authentication limbo");
        }
        if (stashed.isPresent()) {
            InventoryStash.Stashed snapshot = stashed.get();
            var playerData = player.getPersistentDataContainer();
            String restoredRevision = playerData.get(restoredStashKey, PersistentDataType.STRING);
            InventoryRestoreCheckpoint.restore(snapshot.revision().equals(restoredRevision), () -> {
                InventoryCore.restore(player, snapshot.items());
                playerData.set(restoredStashKey, PersistentDataType.STRING, snapshot.revision());
            }, () -> {
                removeQrMaps(player, state);
                PlayerDataCheckpoint.save(player, restoreCheckpointKey, UUID.randomUUID().toString());
            });
        } else {
            removeQrMaps(player, state);
        }
        state.limboReleased = true;
    }

    private void saveAccountAsync(AuthAccount account) {
        if (persistence == null) {
            accounts.save(account);
            return;
        }
        accounts.saveAsync(account, persistence).exceptionally(error -> {
            plugin.getLogger().log(Level.SEVERE, "Could not save auth account " + account.key(), runtimeFailure(error));
            return null;
        });
    }

    private static RuntimeException runtimeFailure(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause);
    }

    private void restorePlayerList(Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other == player) {
                continue;
            }
            PlayerAuthState otherState = states.get(other.getUniqueId());
            if (otherState != null && !otherState.authenticated) {
                continue;
            }
            if (!vanished(other)) {
                player.listPlayer(other);
            }
            if (!vanished(player)) {
                other.listPlayer(player);
            }
        }
    }

    private void accountUnavailable(Player player, AuthAccountStore.AccountFileException failure) {
        plugin.getLogger().log(Level.WARNING, "Could not load authentication account", failure);
        player.kick(Component.text("No se pudo cargar la cuenta. Avisá al staff.", NamedTextColor.RED));
    }

    private void handleInventoryRecoveryFailure(Player player, RuntimeException failure) {
        plugin.getLogger().log(Level.SEVERE, "Could not reconcile inventory for " + player.getName(), failure);
        player.kick(Component.text("No se pudo recuperar tu inventario. Volvé a entrar o avisá al staff.", NamedTextColor.RED));
    }

    private boolean teleportOwned(Player player, PlayerAuthState state, Location target) {
        state.allowTeleport = true;
        try {
            return player.teleport(target);
        } finally {
            state.allowTeleport = false;
        }
    }

    private boolean vanished(Player player) {
        return vanish != null && vanish.contains(player.getUniqueId());
    }

    private void greet(Player player, PlayerAuthState state) {
        player.showTitle(Title.title(
            Component.text(state.registered() ? "Iniciá sesión" : "Registrate", NamedTextColor.LIGHT_PURPLE),
            Component.text("Tu inventario y tu posición están a salvo", NamedTextColor.GRAY),
            Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(4), Duration.ofMillis(500))));
        if (!state.registered()) {
            player.sendMessage(PREFIX + "§fBienvenido, §d" + state.name + "§f. Este nombre todavía no tiene dueño.");
            player.sendMessage(Component.text("» ", NamedTextColor.DARK_GRAY)
                .append(suggest("/register <contraseña> <contraseña>", "/register ", "Crear la cuenta con contraseña")));
            if (settings.pgpEnabled()) {
                player.sendMessage(Component.text("» o con tu clave PGP: ", NamedTextColor.DARK_GRAY)
                    .append(suggest("/register pgp <clave pública>", "/register pgp ",
                        "Pegá: gpg --export --export-options export-minimal <id> | base64 -w0")));
            }
            return;
        }
        player.sendMessage(PREFIX + "§fHola de nuevo, §d" + state.name + "§f. Elegí cómo entrar:");
        listMethods(player, state);
        if (settings.discordAutoPrompt()) {
            startDiscordLogin(player, false);
        }
        if (settings.pluginChannel() && player.getListeningPluginChannels().contains(CHANNEL)) {
            AuthPluginChannel.sendChallenge(this, player, state);
        }
    }

    void listMethods(Player player, PlayerAuthState state) {
        AuthAccount account = state.account;
        Set<AuthMethod> configured = account.configuredMethods();
        if (configured.contains(AuthMethod.PASSWORD) && !state.progress.satisfied(AuthMethod.PASSWORD)) {
            player.sendMessage(line(suggest("/login <contraseña>", "/login ", "Entrar con tu contraseña")));
        }
        if (configured.contains(AuthMethod.TOTP) && !state.progress.satisfied(AuthMethod.TOTP)) {
            player.sendMessage(line(suggest("/login <código de 6 dígitos>", "/login ", "Código de tu app autenticadora")));
        }
        if (linkedDiscord(state).isPresent() && !state.progress.satisfied(AuthMethod.DISCORD)) {
            player.sendMessage(line(command("/login discord", "/login discord", "Aprobar desde un DM de Discord")));
        }
        if (settings.pgpEnabled() && configured.contains(AuthMethod.PGP) && !state.progress.satisfied(AuthMethod.PGP)) {
            player.sendMessage(line(command("/login pgp", "/login pgp", "Firmar un desafío con tu clave")));
        }
        if (settings.patternEnabled() && configured.contains(AuthMethod.PATTERN)
            && !state.progress.satisfied(AuthMethod.PATTERN)) {
            player.sendMessage(line(command("/login patron", "/login patron", "Dibujar tu patrón")));
        }
        if (settings.friendsEnabled() && configured.contains(AuthMethod.FRIEND)
            && !state.progress.satisfied(AuthMethod.FRIEND)) {
            player.sendMessage(line(suggest("/login amigo <jugador>", "/login amigo ", "Que te apruebe un amigo")));
        }
        if (configured.contains(AuthMethod.RECOVERY_CODE)) {
            player.sendMessage(Component.text("   ¿Perdiste el acceso? /login <código de recuperación>",
                NamedTextColor.DARK_GRAY));
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        preAuthorized.values().removeIf(pre -> pre.expiresAt() < now || !pre.connection().isConnected());
        originalSpawns.values().removeIf(spawn -> spawn.expiresAt() < now || !spawn.connection().isConnected());
        premiumGate.prune(now);
        lastDiscordPromptByName.values().removeIf(last -> last + settings.discordPromptCooldownMillis() < now);
        limiter.prune(now);
        for (PlayerAuthState state : List.copyOf(states.values())) {
            if (state.authenticated) {
                if (state.pendingTotpSecret != null && state.securityProofUntil <= now) {
                    state.pendingTotpSecret = null;
                    Player player = Bukkit.getPlayer(state.playerId);
                    if (player != null) {
                        removeQrMaps(player, state);
                    }
                }
                continue;
            }
            Player player = Bukkit.getPlayer(state.playerId);
            if (player == null) {
                continue;
            }
            long limit = (state.registered() ? settings.loginTimeoutSeconds() : settings.registerTimeoutSeconds())
                * 1000L;
            long remaining = limit - (now - state.joinedAtMillis);
            if (remaining <= 0) {
                player.kick(Component.text("Se acabó el tiempo para iniciar sesión.", NamedTextColor.RED));
                continue;
            }
            if (!player.getWorld().equals(limbo)) {
                teleportOwned(player, state, limboSpawn);
            }
            player.sendActionBar(Component.text(state.registered() ? "Iniciá sesión" : "Registrate",
                    NamedTextColor.LIGHT_PURPLE)
                .append(Component.text(" · " + (remaining / 1000L) + "s", NamedTextColor.GRAY)));
        }
    }

    private void onDiscordDecision(String requestId, long discordUserId, boolean approved,
                                   java.util.function.Consumer<String> reply) {
        RuntimeRegistrationScope owner = scope;
        if (owner == null) {
            reply.accept("El sistema de login no está disponible ahora.");
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!owner.generation().isActive()) {
                    reply.accept("El sistema de login no está disponible ahora.");
                    return;
                }
                PlayerAuthState expected = discordRequests.get(requestId);
                Player player = expected == null ? null : Bukkit.getPlayer(expected.playerId);
                PlayerAuthState current = expected == null ? null : states.get(expected.playerId);
                if (!validDiscordDecision(expected, current, player != null && player.isOnline(), requestId,
                    System.currentTimeMillis(), current == null ? Optional.empty() : linkedDiscord(current), discordUserId)) {
                    reply.accept("Esta solicitud ya no es válida.");
                    return;
                }
                discordRequests.remove(requestId, expected);
                current.clearDiscord();
                if (approved) {
                    succeed(player, current, AuthMethod.DISCORD);
                    reply.accept("✅ Ingreso aprobado.");
                } else {
                    limiter.lock(current.addressKey, System.currentTimeMillis(), 30 * 60_000L);
                    player.kick(Component.text("El dueño de la cuenta rechazó este ingreso desde Discord.",
                        NamedTextColor.RED));
                    reply.accept("⛔ Ingreso bloqueado. Esa dirección no podrá entrar por 30 minutos.");
                }
            });
        } catch (RuntimeException unavailable) {
            reply.accept("El sistema de login no está disponible ahora.");
        }
    }

    static boolean validDiscordDecision(PlayerAuthState expected, PlayerAuthState current, boolean online,
                                        String requestId, long now, Optional<Long> linkedId, long discordUserId) {
        return online && expected != null && expected == current && !current.authenticated
            && !current.busy && requestId != null && requestId.equals(current.discordRequestId) && now <= current.discordExpiresAt
            && linkedId.filter(id -> id == discordUserId).isPresent();
    }

    private boolean bounce(PlayerConfigurationConnection connection) {
        InetSocketAddress virtualHost = connection.getVirtualHost();
        String host = settings.premium().publicHost().isBlank()
            ? (virtualHost == null ? "" : virtualHost.getHostString())
            : settings.premium().publicHost();
        if (host.isBlank()) {
            return false;
        }
        connection.transfer(host, settings.premium().publicPort());
        return true;
    }

    private boolean profileExists(String name) {
        if (!premiumIo.tryAcquire()) {
            return false;
        }
        try {
            return mojangProfiles.exists(name);
        } finally {
            premiumIo.release();
        }
    }

    private byte[] readCookie(PlayerConfigurationConnection connection) {
        if (!premiumIo.tryAcquire()) {
            return null;
        }
        try {
            return connection.retrieveCookie(premiumCookieKey).get(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
            return null;
        } finally {
            premiumIo.release();
        }
    }

    private void startPremiumVerifier(BukkitRuntimeRegistrations registrations) {
        AuthSettings.Premium premium = settings.premium();
        if (!premium.enabled() || onlineModeServer) {
            return;
        }
        if (!Bukkit.getServer().isAcceptingTransfers()) {
            plugin.getLogger().warning("auth-system: el inicio premium necesita accepts-transfers=true en "
                + "server.properties; queda desactivado.");
            return;
        }
        int returnPort = premium.returnPort() == 0 ? Bukkit.getPort() : premium.returnPort();
        PremiumVerifierServer server = new PremiumVerifierServer(
            new InetSocketAddress(premium.bindHost(), premium.port()),
            MojangSessionClient.http(premium.sessionServer()),
            (profile, address, handshakeHost) ->
                premiumGate.decide(profile, address, handshakeHost, premium.returnHost(), returnPort),
            plugin.getLogger());
        try {
            server.start();
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "auth-system: no se pudo abrir el verificador premium en el puerto "
                + premium.port() + "; el inicio premium queda desactivado.", ex);
            return;
        }
        this.verifier = registrations.ownCloseable("auth-premium-verifier", server);
        plugin.getLogger().info("auth-system: verificador premium escuchando en " + premium.bindHost() + ":"
            + server.localPort());
    }

    private void preAuthorize(RuntimeRegistrationScope owner, ConnectionKey key,
                              PlayerConfigurationConnection connection, String name, AuthAccount account,
                              long revision, AuthMethod method, UUID premiumId) {
        if (active(owner) && connection.isConnected()) {
            preAuthorized.put(key, new PreAuth(connection, name, account, revision, method, premiumId,
                System.currentTimeMillis() + PREAUTH_MILLIS));
        }
    }

    private boolean active(RuntimeRegistrationScope owner) {
        return owner != null && scope == owner && owner.generation().isActive();
    }

    private static long revision(AuthAccount account) {
        return account == null ? 0L : account.credentialRevision();
    }

    private PlayerAuthState newState(UUID playerId, String name, InetAddress address, AuthAccount account) {
        return new PlayerAuthState(playerId, name, address, secret.addressKey(address), System.currentTimeMillis(),
            account);
    }

    private PlayerAuthState pending(Player player) {
        PlayerAuthState state = states.get(player.getUniqueId());
        if (state == null || state.authenticated) {
            player.sendMessage(PREFIX + "§7Ya iniciaste sesión.");
            return null;
        }
        return allowAttempt(player, state) ? state : null;
    }

    boolean allowAttempt(Player player, PlayerAuthState state) {
        long now = System.currentTimeMillis();
        long lock = Math.max(limiter.lockRemainingMillis(state.addressKey, now),
            limiter.accountLockRemainingMillis(key(state.name), now));
        if (lock > 0) {
            player.sendMessage(PREFIX + "§c" + retryMessage(lock));
            return false;
        }
        return true;
    }

    private static String retryMessage(long millis) {
        return "Demasiados intentos fallidos. Esperá " + (1 + (millis - 1) / 1000L) + " segundos.";
    }

    private boolean createAccount(Player player, AuthAccount account) {
        if (accounts.create(account)) {
            return true;
        }
        player.kick(Component.text("La cuenta cambió. Volvé a entrar.", NamedTextColor.RED));
        return false;
    }

    private boolean requireRegistered(Player player, PlayerAuthState state) {
        if (!state.registered()) {
            player.sendMessage(PREFIX + "§cNo estás registrado. Usá §f/register <contraseña> <contraseña>§c.");
            return false;
        }
        return true;
    }

    private DiscordGateway discordGateway() {
        DiscordIntegrationModule module = discord.get();
        return module == null ? null : module.gateway();
    }

    private void async(Player player, PlayerAuthState expected, Runnable task) {
        async(player, expected, hashExecutor, task);
    }

    private void async(Player player, PlayerAuthState expected, AuthHashExecutor executor, Runnable task) {
        RuntimeRegistrationScope current = scope;
        Runnable unavailable = () -> {
            expected.busy = false;
            player.sendMessage(PREFIX + "§cEl servicio de login está ocupado. Intentá de nuevo en unos segundos.");
        };
        if (current == null || executor == null) {
            unavailable.run();
            return;
        }
        submitHash(executor, expected, guardedHash(current, () -> {
            try {
                task.run();
            } catch (RuntimeException | LinkageError failure) {
                plugin.getLogger().log(Level.WARNING, "auth-system: falló el procesamiento de credenciales", failure);
                sync(player, expected, state -> {
                    state.busy = false;
                    player.sendMessage(PREFIX + "§cNo se pudo procesar el login. Intentá de nuevo.");
                });
            }
        }), () -> player.sendMessage(PREFIX + "§cEl servicio de login está ocupado. Intentá de nuevo en unos segundos."));
    }

    static Runnable guardedHash(RuntimeRegistrationScope owner, Runnable task) {
        return () -> {
            if (owner.generation().isActive()) {
                task.run();
            }
        };
    }

    static boolean submitHash(AuthHashExecutor executor, PlayerAuthState state, Runnable task, Runnable notify) {
        return executor.submit(task, () -> {
            state.busy = false;
            notify.run();
        });
    }

    private void sync(Player player, PlayerAuthState expected, java.util.function.Consumer<PlayerAuthState> callback) {
        RuntimeRegistrationScope current = scope;
        if (current == null) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, current.guard(() ->
            applyIfCurrent(expected, states.get(player.getUniqueId()), player.isOnline(), callback)));
    }

    static void applyIfCurrent(PlayerAuthState expected, PlayerAuthState actual, boolean online,
                               java.util.function.Consumer<PlayerAuthState> callback) {
        if (online && expected != null && actual == expected) {
            callback.accept(actual);
        }
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private void clearState() {
        states.clear();
        preAuthorized.clear();
        originalSpawns.clear();
        connectedNames.clear();
        discordRequests.clear();
        verifier = null;
        hashExecutor = null;
        registrationExecutor = null;
        pgpExecutor = null;
        persistence = null;
        mainThread = null;
        lastDiscordPromptByName.clear();
        scope = null;
    }

    private static InetAddress addressOf(Player player) {
        InetSocketAddress address = player.getConnection().getClientAddress();
        if (address == null || address.getAddress() == null) {
            return InetAddress.getLoopbackAddress();
        }
        return address.getAddress();
    }

    static String maskAddress(InetAddress address) {
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            return (raw[0] & 0xFF) + "." + (raw[1] & 0xFF) + ".x.x";
        }
        return "IPv6 " + HexFormat.of().formatHex(raw, 0, 4) + "::";
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    static Component line(Component content) {
        return Component.text(" » ", NamedTextColor.DARK_GRAY).append(content);
    }

    static Component suggest(String label, String command, String hover) {
        return Component.text(label, NamedTextColor.WHITE)
            .clickEvent(ClickEvent.suggestCommand(command))
            .hoverEvent(HoverEvent.showText(Component.text(hover)));
    }

    static Component command(String label, String command, String hover) {
        return Component.text(label, NamedTextColor.AQUA)
            .clickEvent(ClickEvent.runCommand(command))
            .hoverEvent(HoverEvent.showText(Component.text(hover)));
    }

    // Paper exposes the same raw remote socket in configuration and play, including the TCP source port.
    private record ConnectionKey(UUID playerId, SocketAddress remote, InetAddress address) {
    }

    private record OriginalSpawn(PlayerConfigurationConnection connection, Location location, long expiresAt) {
    }

    private record PreparedJoin(InventoryStash.RawStash raw, boolean wroteNew) {
    }

    private record PreAuth(PlayerConfigurationConnection connection, String name, AuthAccount account, long revision,
                   AuthMethod method, UUID premiumId, long expiresAt) {
        boolean valid(String currentName, AuthAccount currentAccount, long now) {
            return connection.isConnected() && now <= expiresAt && name.equals(currentName)
                && account == currentAccount && revision == AuthModule.revision(currentAccount)
                && (currentAccount == null || !currentAccount.requireTwoFactors());
        }
    }
}

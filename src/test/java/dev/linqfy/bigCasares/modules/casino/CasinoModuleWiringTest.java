package dev.linqfy.bigCasares.modules.casino;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.modules.casino.pit.InventoryStash;
import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CasinoModuleWiringTest {

    @Test
    void exposesAStableIdAndIsANoOpWithoutAPlugin() {
        CasinoModule module = new CasinoModule(null);
        assertEquals("casino", module.getId());
        assertDoesNotThrow(() -> module.onEnable(new RuntimeRegistrationScope()));
        assertFalse(module.isOpen());
        assertDoesNotThrow(module::onDisable);
    }

    @Test
    void inventoryRecoveryChecksAuthenticationAndListensForTheRelease() throws Exception {
        CompiledClass listener = CompiledClass.of(getClass(), CasinoListener.class.getName());
        assertTrue(listener.calls("dev/linqfy/bigCasares/modules/auth/AuthReadyEvent", "player"));
        assertTrue(listener.calls("dev/linqfy/bigCasares/modules/casino/CasinoRuntime", "recover"));
        CompiledClass runtime = CompiledClass.of(getClass(), CasinoRuntime.class.getName());
        assertTrue(runtime.calls("dev/linqfy/bigCasares/modules/auth/AuthReadiness", "awaitingAuthentication"));
    }

    @Test
    void diskOnlyFightStashDoesNotClaimLiveCustody(@TempDir Path folder) throws Exception {
        UUID player = UUID.randomUUID();
        Files.writeString(folder.resolve(player + ".yml"), "items: []");
        InventoryStash stash = new InventoryStash(folder.toFile(), Logger.getAnonymousLogger());
        assertTrue(stash.has(player));
        assertFalse(stash.ownsInventory(player));
    }

    @Test
    void moduleIsRegisteredDeclaredAndEnabledByDefault() throws Exception {
        CompiledClass main = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.BigCasares");
        assertTrue(main.calls("dev/linqfy/bigCasares/modules/casino/CasinoModule", "<init>"));
        assertEquals(CasinoModule.class, BigCasares.class.getMethod("getCasinoModule").getReturnType());

        YamlConfiguration plugin = new YamlConfiguration();
        plugin.options().pathSeparator('/');
        plugin.load(new File("src/main/resources/plugin.yml"));
        assertTrue(plugin.isConfigurationSection("commands/casino"));
        assertEquals("op", plugin.getString("permissions/bigcasares.casino.admin/default"));
        assertTrue(plugin.getBoolean("permissions/bigcasares.*/children/bigcasares.casino.admin"));
        assertTrue(plugin.getStringList("softdepend").contains("Vault"), "the casino needs Vault but must not hard-depend on it");

        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("modules.casino.enabled"));
    }

    @Test
    void pitRestoreAsyncFailsClosedOnUncertainRecovery(@TempDir Path folder) throws Exception {
        UUID playerId = UUID.randomUUID();
        String revision = UUID.randomUUID().toString();
        Files.writeString(folder.resolve(playerId + ".yml"),
            "revision: " + revision + "\nrecovery-pending: true\nitems: ['']\n");
        PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
            PersistentDataContainer.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class},
            (proxy, method, args) -> null);
        Player player = (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerId;
                case "getName" -> "Fighter";
                case "isOnline" -> true;
                case "getPersistentDataContainer" -> pdc;
                default -> null;
            });
        try (AsyncPersistence persistence = new AsyncPersistence("casino-pit-test")) {
            InventoryStash stash = new InventoryStash(folder.toFile(), Logger.getAnonymousLogger(),
                persistence, Runnable::run);
            assertTrue(stash.has(playerId));
            assertEquals(null, stash.restoreAsync(player, null).get(5, TimeUnit.SECONDS));
            assertTrue(stash.has(playerId));
            assertFalse(stash.ownsInventory(playerId));
        }
    }
}

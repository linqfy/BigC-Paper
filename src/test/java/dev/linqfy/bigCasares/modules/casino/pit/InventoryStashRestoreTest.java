package dev.linqfy.bigCasares.modules.casino.pit;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class InventoryStashRestoreTest {

    @Test
    void invalidStashIsKeptAndRestoreNeverAccessesTheLiveInventory(@TempDir Path folder) throws Exception {
        UUID playerId = UUID.randomUUID();
        Player player = Player.class.cast(Proxy.newProxyInstance(
            Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getName" -> "Fighter";
                    default -> throw new AssertionError("Restore accessed player state through " + method.getName());
                }));
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        InventoryStash stash = new InventoryStash(folder.toFile(), logger);
        Path saved = folder.resolve(playerId + ".yml");
        for (String contents : List.of(
            "items: [",
            "level: 2",
            "items: []",
            "items: ['', 42]",
            "items: ['', 'invalid?base64']",
            "items: ['']\nexp: 99",
            "items: ['']\nreturn: invalid")) {
            Files.writeString(saved, contents);
            assertNull(stash.restore(player));
            assertEquals(contents, Files.readString(saved));
        }
    }
}

package dev.linqfy.bigCasares.modules.jeremy;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class JeremySafetyContractTest {

    @Test
    void jeremyShipsOnlyItsBetterModelAssetAndNoResourcePackFiles() throws Exception {
        try (var paths = Files.walk(Path.of("resourcepack"))) {
            assertFalse(paths.anyMatch(path -> path.getFileName().toString().toLowerCase().contains("jeremy")));
        }
        try (var paths = Files.walk(Path.of("src/main/resources"))) {
            List<String> assets = paths
                .filter(path -> path.getFileName().toString().toLowerCase().contains("jeremy"))
                .map(path -> path.toString().replace('\\', '/'))
                .toList();
            assertEquals(List.of("src/main/resources/bettermodel/models/bigcasares_jeremy.bbmodel"), assets);
        }
    }

}

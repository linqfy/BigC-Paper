package dev.linqfy.bigCasares.modules.worldpacks;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPackModuleWiringTest {

    @Test
    void exposesStableModuleId() {
        assertEquals("world-packs", new WorldPackModule(null).getId());
        assertEquals(WorldPackModule.MODULE_ID, new WorldPackModule(null).getId());
    }

    @Test
    void bigCasaresRegistersTheModule() throws Exception {
        CompiledClass main = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.BigCasares");
        assertTrue(main.calls("dev/linqfy/bigCasares/modules/worldpacks/WorldPackModule", "<init>"),
            "BigCasares has to create the module");
        assertTrue(main.calls("dev/linqfy/bigCasares/module/ModuleManager", "register"));
    }

    @Test
    void commandPermissionAndDefaultSwitchAreDeclared() throws Exception {
        YamlConfiguration plugin = new YamlConfiguration();
        plugin.options().pathSeparator('/');
        plugin.load(new File("src/main/resources/plugin.yml"));
        assertEquals("bigcasares.worldpacks.admin", plugin.getString("commands/worldpacks/permission"));
        assertEquals("op", plugin.getString("permissions/bigcasares.worldpacks.admin/default"));
        assertTrue(plugin.getBoolean("permissions/bigcasares.*/children/bigcasares.worldpacks.admin"));

        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("modules.world-packs.enabled"));
        assertTrue(config.getBoolean("world-packs.loot-patch"));
        assertTrue(config.getBoolean("world-packs.density-patch"));
        assertFalse(config.getBoolean("world-packs.first-run.auto-reset-world"));
    }
}

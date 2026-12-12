package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.module.runtime.RuntimeRegistrationScope;
import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoModuleWiringTest {

    @Test
    void exposesStableModuleId() {
        assertEquals("relleno", new RellenoModule(null).getId());
    }

    @Test
    void enableAndDisableWithoutAPluginAreNoOps() {
        RellenoModule module = new RellenoModule(null);
        assertDoesNotThrow(() -> module.onEnable(new RuntimeRegistrationScope()));
        assertDoesNotThrow(module::onDisable);
    }

    @Test
    void moduleIsRegisteredDeclaredAndEnabledByDefault() throws Exception {
        CompiledClass main = CompiledClass.of(getClass(), "dev.linqfy.bigCasares.BigCasares");
        assertTrue(main.calls("dev/linqfy/bigCasares/modules/relleno/RellenoModule", "<init>"));
        assertEquals(RellenoModule.class, BigCasares.class.getMethod("getRellenoModule").getReturnType());

        YamlConfiguration plugin = new YamlConfiguration();
        plugin.options().pathSeparator('/');
        plugin.load(new File("src/main/resources/plugin.yml"));
        assertEquals("bigcasares.relleno.admin", plugin.getString("commands/relleno/permission"));
        assertEquals("op", plugin.getString("permissions/bigcasares.relleno.admin/default"));
        assertTrue(plugin.getBoolean("permissions/bigcasares.*/children/bigcasares.relleno.admin"));

        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("modules.relleno.enabled"));
        RellenoSettings settings = RellenoSettings.from(config);
        assertEquals(RellenoSettings.defaults(), settings);
    }
}

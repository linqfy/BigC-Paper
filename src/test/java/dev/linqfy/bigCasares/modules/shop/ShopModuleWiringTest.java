package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.testsupport.CompiledClass;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopModuleWiringTest {

    @Test
    void exposesStableModuleIdAndWiresRecoveryAndPermissions() throws Exception {
        assertEquals("entity-shop-system", new ShopModule(null).getId());
        CompiledClass module = CompiledClass.of(getClass(), ShopModule.class.getName());
        assertTrue(module.calls("dev/linqfy/bigCasares/module/runtime/AsyncPersistence", "<init>"));
        assertTrue(module.calls("dev/linqfy/bigCasares/modules/shop/ShopService", "recover"));

        YamlConfiguration plugin = new YamlConfiguration();
        plugin.options().pathSeparator('/');
        plugin.load(new File("src/main/resources/plugin.yml"));
        assertEquals("op", plugin.getString("permissions/bigcasares.shop.admin/default"));
        assertTrue(plugin.getBoolean("permissions/bigcasares.*/children/bigcasares.shop.admin"));
    }
}

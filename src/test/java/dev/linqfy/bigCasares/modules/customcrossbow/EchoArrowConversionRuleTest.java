package dev.linqfy.bigCasares.modules.customcrossbow;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** Only echo shards turn into echo arrows (the plugin-data check needs a server: checked in game). */
class EchoArrowConversionRuleTest {
    @Test
    void otherItemsDoNot() {
        assertFalse(EchoArrowConversionListener.isPlainEchoShard(null));
        assertFalse(EchoArrowConversionListener.isPlainEchoShard(new ItemStack(Material.ARROW)));
    }
}

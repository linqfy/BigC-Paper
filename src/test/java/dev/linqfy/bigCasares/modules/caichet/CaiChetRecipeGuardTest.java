package dev.linqfy.bigCasares.modules.caichet;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Los objetos del modulo no se gastan en recetas vanilla; solo entran en las del modulo. */
class CaiChetRecipeGuardTest {

    @Test
    void moduleItemsCannotFeedVanillaRecipes() {
        assertTrue(CaiChetRecipeGuard.blocks(List.of("pantalon_ojo"), NamespacedKey.minecraft("book")));
        assertTrue(CaiChetRecipeGuard.blocks(List.of("jarra", "botella"), NamespacedKey.minecraft("map")));
        assertTrue(CaiChetRecipeGuard.blocks(List.of("llave"), null), "sin receta conocida tambien se bloquea");
    }

    @Test
    void theModuleRecipesAndOrdinaryCraftingStillWork() {
        assertFalse(CaiChetRecipeGuard.blocks(List.of("reloj_suenos", "reloj_suenos", "reloj_suenos",
            "reloj_suenos"), DreamItems.RECIPE_KEY));
        assertFalse(CaiChetRecipeGuard.blocks(List.of(), NamespacedKey.minecraft("book")), "papel comun");
    }
}

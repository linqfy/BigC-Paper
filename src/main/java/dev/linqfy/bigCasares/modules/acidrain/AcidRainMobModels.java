package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.model.JavaModelKeys;

/** Stable visual model selection for each Acid Rain mob family. */
final class AcidRainMobModels {

    private AcidRainMobModels() {
    }

    static String modelKeyFor(AcidRainMobType type) {
        return switch (type) {
            case CRAWLER -> JavaModelKeys.TOXIC_CRAWLER;
            case BRUTE -> JavaModelKeys.TOXIC_BRUTE;
            case SPITTER -> JavaModelKeys.TOXIC_SPITTER;
        };
    }

    /** Model scale against the vanilla hitbox (spider 1.4 x 0.9, husk and bogged 0.6 x 2). */
    static float scaleFor(AcidRainMobType type) {
        return switch (type) {
            case CRAWLER -> 1.0f;
            case BRUTE -> 1.0f;
            case SPITTER -> 1.0f;
        };
    }
}

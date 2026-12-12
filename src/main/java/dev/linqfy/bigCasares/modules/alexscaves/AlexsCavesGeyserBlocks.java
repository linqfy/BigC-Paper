package dev.linqfy.bigCasares.modules.alexscaves;

import org.geysermc.event.PostOrder;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.block.custom.CustomBlockData;
import org.geysermc.geyser.api.block.custom.component.CustomBlockComponents;
import org.geysermc.geyser.api.block.custom.component.GeometryComponent;
import org.geysermc.geyser.api.block.custom.component.MaterialInstance;
import org.geysermc.geyser.api.event.EventRegistrar;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomBlocksEvent;

import java.util.List;
import java.util.logging.Logger;

/**
 * Gives Bedrock players the module's note block states through Geyser's API: each state is its own custom block
 * (no properties, so Bedrock's limit of 16 values per property never applies) overriding that Java state. See
 * {@link NoteBlockOverrides} for why they are not in the mapping file. Geyser defines its blocks once, at startup;
 * this class is only loaded when Geyser is on this server.
 */
final class AlexsCavesGeyserBlocks implements EventRegistrar {
    /** Bedrock's built-in full cube geometry. */
    static final String FULL_BLOCK = "minecraft:geometry.full_block";
    private final GeyserApi api = GeyserApi.api();
    private final List<NoteBlockOverrides.Override> overrides;
    private final Logger logger;

    AlexsCavesGeyserBlocks(List<NoteBlockOverrides.Override> overrides, Logger logger) {
        this.overrides = List.copyOf(overrides);
        this.logger = logger;
        try {
            api.eventBus().subscribe(this, GeyserDefineCustomBlocksEvent.class, this::onDefineCustomBlocks, PostOrder.LAST);
        } catch (LinkageError unordered) {
            // A Floodgate copy of the event classes can make the ordered call unlinkable (see GeyserRuntimeBridge).
            api.eventBus().subscribe(this, GeyserDefineCustomBlocksEvent.class, this::onDefineCustomBlocks);
        }
    }

    void close() {
        api.eventBus().unregisterAll(this);
    }

    private void onDefineCustomBlocks(GeyserDefineCustomBlocksEvent event) {
        int registered = 0;
        for (NoteBlockOverrides.Override override : overrides) {
            try {
                CustomBlockComponents.Builder components = CustomBlockComponents.builder();
                if (override.displayName() != null) {
                    components.displayName(override.displayName());
                }
                // A cube with no geometry shows as dirt on Bedrock 26.6x: full blocks name Bedrock's own cube.
                components.geometry(GeometryComponent.builder()
                    .identifier(override.geometry() != null ? override.geometry() : FULL_BLOCK).build());
                override.materials().forEach((face, material) -> {
                    MaterialInstance.Builder instance = MaterialInstance.builder().texture(material.texture());
                    if (material.renderMethod() != null) {
                        instance.renderMethod(material.renderMethod());
                    }
                    if (material.faceDimming() != null) {
                        instance.faceDimming(material.faceDimming());
                    }
                    if (material.ambientOcclusion() != null) {
                        instance.ambientOcclusion(material.ambientOcclusion());
                    }
                    components.materialInstance(face, instance.build());
                });
                CustomBlockData block = CustomBlockData.builder()
                    .name(override.name())
                    .includedInCreativeInventory(false)
                    .components(components.build())
                    .build();
                event.register(block);
                event.registerOverride(override.javaState(), block.defaultBlockState());
                registered++;
            } catch (RuntimeException failure) {
                logger.warning("[AlexsCaves] Bedrock: no se pudo registrar " + override.name() + ": " + failure.getMessage());
            }
        }
        logger.info("[AlexsCaves] Bedrock: " + registered + " bloques de nota del módulo registrados en Geyser.");
    }
}

package dev.linqfy.bigCasares.modules.resourcepack;

import java.util.List;

/**
 * What seeding {@code content/pack} did: files copied because they were missing, files kept as the server has them,
 * entries added to kept shared files ("shared/registry.yml: gas-mask"), and kept shared files whose format could not
 * be extended safely and need an operator.
 */
public record RuntimePackSeedResult(int copiedFiles, int preservedFiles, List<String> addedEntries,
                                    List<String> needsReview) {

    public RuntimePackSeedResult {
        if (copiedFiles < 0 || preservedFiles < 0) {
            throw new IllegalArgumentException("Seed file counts must be non-negative");
        }
        addedEntries = List.copyOf(addedEntries);
        needsReview = List.copyOf(needsReview);
    }
}

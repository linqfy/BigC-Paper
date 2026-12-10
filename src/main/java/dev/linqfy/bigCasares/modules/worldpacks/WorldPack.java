package dev.linqfy.bigCasares.modules.worldpacks;

import java.util.Objects;

/**
 * One third-party world-generation datapack that the server installs unmodified and then
 * patches locally. The archive is never bundled with the plugin: it is fetched from its
 * official download URL or supplied by the operator in the local cache.
 *
 * @param id          stable module id, also the config key under {@code world-packs.packs}
 * @param folder      folder name under {@code <level>/datapacks}
 * @param fileName    cached archive file name
 * @param downloadUrl official download URL; blank when the archive must be supplied locally
 * @param sha256      expected SHA-256 of the archive
 * @param bytes       expected archive size in bytes, for diagnostics
 */
public record WorldPack(String id, String folder, String fileName, String downloadUrl, String sha256, long bytes) {

    public WorldPack {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(fileName, "fileName");
        downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
        sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(java.util.Locale.ROOT);
        if (!id.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack id: " + id);
        }
        if (!folder.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack folder: " + folder);
        }
        if (!fileName.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack file name: " + fileName);
        }
        if (sha256.length() != 64) {
            throw new IllegalArgumentException("World-pack " + id + " needs a SHA-256 digest");
        }
        if (bytes < 0) {
            throw new IllegalArgumentException("World-pack " + id + " size must not be negative");
        }
    }

    public boolean downloadable() {
        return !downloadUrl.isBlank();
    }
}

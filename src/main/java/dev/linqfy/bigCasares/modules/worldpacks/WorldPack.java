package dev.linqfy.bigCasares.modules.worldpacks;

import java.util.Locale;
import java.util.Objects;

/**
 * One third-party world-generation datapack. The archive is never bundled with the plugin:
 * it is fetched from its official download URL or supplied by the operator in the local
 * cache. Packs with {@code patchFiles=false} are installed byte-for-byte and any balance
 * filtering happens at runtime instead, which is required for all-rights-reserved packs.
 *
 * @param id             stable module id, also the config key under {@code world-packs.packs}
 * @param folder         folder name under {@code <level>/datapacks}; overlays share their base folder
 * @param fileName       cached archive file name
 * @param downloadUrl    official download URL; blank when the archive must be supplied locally
 * @param sha256         expected SHA-256 of the archive
 * @param bytes          expected archive size in bytes, for diagnostics
 * @param patchFiles     whether our server-local loot/density patches may edit this pack
 * @param overlayOn      id of the base pack this archive is extracted over, or blank
 * @param defaultEnabled whether a new install enables it without an explicit toggle
 */
public record WorldPack(
    String id,
    String folder,
    String fileName,
    String downloadUrl,
    String sha256,
    long bytes,
    boolean patchFiles,
    String overlayOn,
    boolean defaultEnabled
) {

    public WorldPack(
        String id,
        String folder,
        String fileName,
        String downloadUrl,
        String sha256,
        long bytes
    ) {
        this(id, folder, fileName, downloadUrl, sha256, bytes, true, "", true);
    }

    public WorldPack {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(fileName, "fileName");
        downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
        sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
        overlayOn = overlayOn == null ? "" : overlayOn.trim().toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack id: " + id);
        }
        if (!folder.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack folder: " + folder);
        }
        if (!fileName.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack file name: " + fileName);
        }
        if (!overlayOn.isEmpty() && !overlayOn.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsafe world-pack overlay id: " + overlayOn);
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

    public boolean overlay() {
        return !overlayOn.isEmpty();
    }
}

package dev.linqfy.bigCasares.modules.resourcepack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Extracts the packaged pack sources into the server's {@code content/pack}: a missing file is copied, an existing one
 * is kept as the server has it, except that the registry and the lang files get the entries a new version adds
 * ({@link PackSourceMerge}).
 */
public final class RuntimePackSourceSeeder {

    public RuntimePackSeedResult seed(InputStream seedArchive, Path destination) throws IOException {
        Objects.requireNonNull(seedArchive, "seedArchive");
        Path root = Objects.requireNonNull(destination, "destination").toAbsolutePath().normalize();
        Files.createDirectories(root);
        int copied = 0;
        int preserved = 0;
        List<String> added = new ArrayList<>();
        List<String> needsReview = new ArrayList<>();
        Set<String> entries = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(seedArchive)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (!entries.add(name)) {
                    throw new IllegalArgumentException("Duplicate seed entry: " + name);
                }
                Path target = safeTarget(root, name);
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else if (Files.exists(target)) {
                    preserved++;
                    if (PackSourceMerge.merges(name)) {
                        merge(name, target, new String(zip.readAllBytes(), StandardCharsets.UTF_8), added, needsReview);
                    }
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target);
                    copied++;
                }
                zip.closeEntry();
            }
        }
        return new RuntimePackSeedResult(copied, preserved, added, needsReview);
    }

    private static void merge(String name, Path target, String shipped, List<String> added, List<String> needsReview)
        throws IOException {
        PackSourceMerge.Outcome outcome = PackSourceMerge.merge(name,
            Files.readString(target, StandardCharsets.UTF_8), shipped);
        if (outcome.unreadable()) {
            needsReview.add(name);
            return;
        }
        if (outcome.text() == null) return;
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temporary, outcome.text(), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
        added.add(name + ": " + String.join(", ", outcome.added()));
    }

    private static Path safeTarget(Path root, String entryName) {
        if (entryName.isBlank() || entryName.startsWith("/") || entryName.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Unsafe seed entry: " + entryName);
        }
        Path target = root.resolve(entryName).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("Unsafe seed entry: " + entryName);
        }
        return target;
    }
}

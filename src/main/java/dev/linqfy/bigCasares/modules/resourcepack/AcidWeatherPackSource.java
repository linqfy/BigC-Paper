package dev.linqfy.bigCasares.modules.resourcepack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The acid rain weather layer (green rain and haze) as shipped in the plugin jar. Its shaders are tied to the game
 * version and to the storm code, so like the panel shader it is read from the jar on every start instead of the
 * editable pack copy, which a new jar never overwrites.
 */
final class AcidWeatherPackSource {
    static final String JAR_ROOT = "acid-weather/";
    static final List<String> FILES = List.of(
        "pack.mcmeta",
        "assets/minecraft/shaders/include/fog.glsl",
        "assets/minecraft/textures/environment/rain.png");

    private AcidWeatherPackSource() {}

    /** Copies the layer from the jar into a fresh {@code target} directory and returns it. */
    static Path extract(Class<?> owner, Path target) throws IOException {
        if (Files.exists(target)) {
            try (Stream<Path> old = Files.walk(target)) {
                for (Path path : old.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        for (String file : FILES) {
            try (InputStream input = owner.getResourceAsStream("/" + JAR_ROOT + file)) {
                if (input == null) throw new IOException("Missing acid weather asset in the plugin jar: " + file);
                Path destination = target.resolve(file);
                Files.createDirectories(destination.getParent() == null ? target : destination.getParent());
                Files.copy(input, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return target;
    }
}

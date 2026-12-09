package dev.linqfy.bigCasares.modules.resourcepack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidWeatherPackTest {
    @Test
    void servesOnlyTheWeatherAssetsFromTheirOwnImmutableArchive(@TempDir Path root) throws Exception {
        Path source = Path.of("src/main/resources/acid-weather");
        String fog = "assets/minecraft/shaders/include/fog.glsl";
        String rain = "assets/minecraft/textures/environment/rain.png";
        assertFalse(Files.exists(Path.of("resourcepack/java").resolve(fog)));
        assertFalse(Files.exists(Path.of("resourcepack/java").resolve(rain)));
        Path artifacts = root.resolve("artifacts");
        var settings = new EmbeddedPackHttpSettings("127.0.0.1", 0, URI.create("http://localhost/"), 2);
        try (var http = new EmbeddedPackHttpServer(artifacts, settings)) {
            http.start();
            var publisher = new PackArtifactPublisher(root);
            var pack = publisher.publishAcidWeather(source, http::localUri).orElseThrow();
            String name = Path.of(pack.uri().getPath()).getFileName().toString();
            assertTrue(name.matches("acid-weather-java-[0-9a-f]{16}\\.zip"));
            assertEquals(pack.id(), publisher.publishAcidWeather(source, http::localUri).orElseThrow().id());
            var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(pack.uri()).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, response.statusCode());
            assertArrayEquals(pack.sha1(), MessageDigest.getInstance("SHA-1").digest(response.body()));
            try (var archive = new ZipFile(artifacts.resolve(name).toFile())) {
                // The plugin ships exactly these files in its jar and publishes them from there.
                assertEquals(Set.copyOf(AcidWeatherPackSource.FILES), Set.of("pack.mcmeta", fog, rain));
                assertEquals(Set.of("pack.mcmeta", fog, rain),
                    archive.stream().map(entry -> entry.getName()).collect(Collectors.toSet()));
                var image = ImageIO.read(archive.getInputStream(archive.getEntry(rain)));
                int visible = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int pixel = image.getRGB(x, y);
                        if ((pixel >>> 24) == 0) continue;
                        int green = (pixel >>> 8) & 255;
                        assertTrue(green > ((pixel >>> 16) & 255) && green > (pixel & 255));
                        visible++;
                    }
                }
                assertTrue(visible > 0 && visible < image.getWidth() * image.getHeight() / 4);
            }
        }
    }
}

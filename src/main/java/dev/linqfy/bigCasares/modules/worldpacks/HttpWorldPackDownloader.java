package dev.linqfy.bigCasares.modules.worldpacks;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Downloads pinned archives from the official CDN over HTTPS. */
public final class HttpWorldPackDownloader implements WorldPackDownloader {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(2);
    private static final String USER_AGENT = "BigCasares-WorldPacks/1.0 (github.com/linqfy/BigC-paper)";

    private final HttpClient client;

    public HttpWorldPackDownloader() {
        this(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(
            HttpClient.Redirect.NORMAL).build());
    }

    HttpWorldPackDownloader(HttpClient client) {
        this.client = client;
    }

    @Override
    public void download(String url, Path destination) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .timeout(REQUEST_TIMEOUT)
            .header("User-Agent", USER_AGENT)
            .GET()
            .build();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " for " + url);
            }
            Files.createDirectories(destination.getParent());
            try (InputStream body = response.body()) {
                Files.copy(body, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while downloading " + url, interrupted);
        }
    }
}

package dev.linqfy.bigCasares.modules.worldpacks;

import java.io.IOException;
import java.nio.file.Path;

/** Fetches a world-pack archive into a local file. Tests replace it with a local copy. */
public interface WorldPackDownloader {

    void download(String url, Path destination) throws IOException;
}

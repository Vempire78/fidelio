package dev.fidelio;

import dev.fidelio.storage.RecordingLibrary;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

public final class FidelioClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("Fidelio");

    @Override
    public void onInitializeClient() {
        try {
            RecordingLibrary library = new RecordingLibrary(
                    FabricLoader.getInstance().getGameDir().resolve("fidelio/recordings"));
            LOG.info("Fidelio ready, {} recording file(s) found", library.list().size());
        } catch (IOException e) {
            LOG.error("Could not open the recordings folder", e);
        }
    }
}

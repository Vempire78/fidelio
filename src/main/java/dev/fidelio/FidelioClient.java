package dev.fidelio;

import dev.fidelio.capture.CaptureHandler;
import dev.fidelio.capture.Recorder;
import dev.fidelio.config.FidelioConfig;
import dev.fidelio.mixin.ClientConnectionAccessor;
import dev.fidelio.mixin.LoginHandlerAccessor;
import dev.fidelio.replay.Replays;
import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.ui.PauseControls;
import dev.fidelio.ui.TitleButton;
import dev.fidelio.view.ViewCapture;
import io.netty.channel.Channel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.network.ClientConnection;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class FidelioClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("Fidelio");
    private final ViewCapture viewCapture = new ViewCapture();
    private byte[] lastPosition;
    private int ticks;

    @Override
    public void onInitializeClient() {
        Recorder recorder;
        FidelioConfig config = new FidelioConfig(
                FabricLoader.getInstance().getConfigDir().resolve("fidelio.properties"));
        try {
            config.load();
        } catch (IOException e) {
            LOG.error("Could not read settings, using defaults", e);
        }
        try {
            RecordingLibrary library = new RecordingLibrary(
                    FabricLoader.getInstance().getGameDir().resolve("fidelio/recordings"));
            LOG.info("Fidelio ready, {} recording file(s) found", library.list().size());
            library.recoverSessions();
            recorder = new Recorder(library);
            PauseControls.register(recorder, config);
            Replays.register(config);
            TitleButton.register(library, config);
        } catch (IOException e) {
            LOG.error("Could not open the recordings folder", e);
            return;
        }

        KeyBinding stopKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.fidelio.stop", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F8, "category.fidelio"));

        // Recording has to begin at login, or playback would lack the world data.
        ClientLoginConnectionEvents.INIT.register((handler, client) -> {
            ClientConnection connection = ((LoginHandlerAccessor) handler).fidelio$connection();
            if (connection.isLocal()) return; // singleplayer is not supported yet
            if (Replays.active()) return; // never record a replay
            Channel channel = ((ClientConnectionAccessor) connection).fidelio$channel();
            channel.eventLoop().execute(() -> {
                if (channel.pipeline().get("splitter") == null) {
                    LOG.warn("Unknown network pipeline, not recording");
                    return;
                }
                CaptureHandler capture = new CaptureHandler(recorder);
                channel.pipeline().addAfter("splitter", "fidelio_capture", capture);
                recorder.open(capture, SharedConstants.getGameVersion().getName(),
                        SharedConstants.getProtocolVersion(), config.autoRecord);
            });
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (stopKey.wasPressed()) {
                if (!recorder.saveAsync() && client.player != null) {
                    client.player.sendMessage(Text.literal("Fidelio: no recording to save"), true);
                }
            }
            tick(client, recorder, config);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> recorder.shutdown());
    }

    private void tick(MinecraftClient client, Recorder recorder, FidelioConfig config) {
        if (client.player == null) return;
        String message = recorder.takeMessage();
        if (message != null && (config.chatMessages
                || message.contains("failed") || message.contains("could not"))) client.player.sendMessage(Text.literal(message), false);

        Object owner = recorder.owner();
        if (owner == null) return;
        viewCapture.tick(client, recorder, owner);

        // The server does not send your own movement back, so it is saved here.
        byte[] position = ByteBuffer.allocate(32)
                .putDouble(client.player.getX())
                .putDouble(client.player.getY())
                .putDouble(client.player.getZ())
                .putFloat(client.player.getYaw())
                .putFloat(client.player.getPitch())
                .array();
        if (ticks % config.positionInterval == 0 && !Arrays.equals(position, lastPosition)) {
            recorder.write(owner, Recorder.SELF_POSITION, position);
            lastPosition = position;
        }

        if (++ticks % 20 == 0 && config.recordingTimer && recorder.elapsedMillis() >= 0) {
            int seconds = recorder.elapsedMillis() / 1000;
            client.player.sendMessage(Text.literal(
                    String.format(recorder.state() == Recorder.State.PAUSED ? "|| PAUSED %02d:%02d" : "● REC %02d:%02d", seconds / 60, seconds % 60)), true);
        }
    }
}

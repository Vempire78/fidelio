package dev.fidelio.replay;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import dev.fidelio.config.FidelioConfig;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** The single running replay. All methods are used on the game thread. */
public final class Replays {
    private static final Logger LOG = LoggerFactory.getLogger("Fidelio");
    private static ReplaySession session;
    private static Screen returnTo;
    private static boolean controls;
    private static boolean loading;

    /** True while a replay exists, so that it is never recorded itself. */
    public static boolean active() {
        return session != null;
    }

    /** Length of one client tick: longer for slow motion, endless while paused. */
    public static float tickMillis(float normal) {
        if (session == null) return normal;
        // Fewer world ticks while seeking leaves more time for loading.
        if (session.loading()) return 100;
        Screen screen = MinecraftClient.getInstance().currentScreen;
        if (session.clock().paused() && (screen == null || screen instanceof ReplayScreen)) return 1.0e9f;
        return normal / session.clock().speed();
    }

    /** True for the replay player when the recording drives its animation. */
    public static boolean animates(Object entity) {
        return session != null && entity == MinecraftClient.getInstance().player && session.view().animated();
    }

    public static boolean blocksLimbUpdate(Object entity) {
        return animates(entity) && !session.view().updatingLimbs();
    }

    /** True while the world is hidden because a seek is in progress. */
    public static boolean seeking() {
        return session != null && session.loading();
    }

    private static FidelioConfig config;

    static FidelioConfig config() {
        return config;
    }

    public static void register(FidelioConfig settings) {
        config = settings;
        ClientTickEvents.END_CLIENT_TICK.register(Replays::tick);
        HudRenderCallback.EVENT.register((context, tickCounter) -> {
            if (session == null) return;
            if (session.loading()) ReplayScreen.cover(context, session);
            else session.view().draw(context, tickCounter.getTickProgress(false));
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (session != null) session.close();
        });
    }

    /** Checks the file in the background, then starts playing it. */
    public static void open(Path file, Screen parent, Consumer<String> status) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (loading || session != null || client.world != null) return;
        loading = true;
        status.accept("Loading replay...");
        CompletableFuture.supplyAsync(() -> {
            try {
                return ReplayIndex.scan(file);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).whenComplete((index, error) -> client.execute(() -> {
            loading = false;
            if (client.currentScreen != parent) return; // the player left the list
            if (error != null) {
                status.accept("This recording is damaged");
                LOG.error("Could not read {}", file, error);
            } else if (index.protocol != SharedConstants.getProtocolVersion()) {
                status.accept("Recorded with another Minecraft version");
            } else if (index.duration() <= 0) {
                status.accept("This recording has nothing to show");
            } else {
                status.accept("");
                start(file, parent, index);
            }
        }));
    }

    private static void start(Path file, Screen parent, ReplayIndex index) {
        returnTo = parent;
        controls = true;
        session = new ReplaySession(file, index);
        try {
            session.open();
            MinecraftClient.getInstance().setScreen(new ReplayScreen(session));
        } catch (Exception e) {
            fail(e);
        }
    }

    static void hideControls() {
        controls = false;
        MinecraftClient.getInstance().setScreen(null);
    }

    static void stop() {
        if (session == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        Screen back = returnTo;
        session.close();
        client.disconnect(back);
        session.view().restore();
        session = null;
        client.setScreen(back);
    }

    private static void fail(Exception e) {
        LOG.error("Replay failed", e);
        Screen back = returnTo;
        stop();
        MinecraftClient.getInstance().setScreen(new DisconnectedScreen(back,
                Text.literal("Fidelio could not play this recording"), Text.literal(String.valueOf(e.getMessage()))));
    }

    private static void tick(MinecraftClient client) {
        if (session == null) return;
        try {
            session.tick();
        } catch (Exception e) {
            fail(e);
            return;
        }
        Screen screen = client.currentScreen;
        if (screen instanceof GameMenuScreen) {
            controls = true; // the menu button brings the controls back
            client.setScreen(new ReplayScreen(session));
        } else if (screen instanceof HandledScreen<?> || screen instanceof DeathScreen) {
            client.setScreen(null);
        } else if (screen == null && controls && client.world != null) {
            client.setScreen(new ReplayScreen(session));
        }
    }

    private Replays() {}
}

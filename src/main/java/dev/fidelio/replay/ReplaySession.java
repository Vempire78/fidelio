package dev.fidelio.replay;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.network.ClientLoginNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.network.packet.s2c.common.ResourcePackSendS2CPacket;
import net.minecraft.network.packet.s2c.common.ServerTransferS2CPacket;
import net.minecraft.network.packet.s2c.login.LoginDisconnectS2CPacket;
import net.minecraft.network.packet.s2c.login.LoginHelloS2CPacket;
import net.minecraft.network.packet.s2c.play.DeathMessageS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenHorseScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenWrittenBookS2CPacket;
import net.minecraft.network.packet.s2c.play.SignEditorOpenS2CPacket;
import net.minecraft.network.state.LoginStates;
import net.minecraft.world.GameMode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * Replays recorded packets through Minecraft's own network code, on a connection that
 * goes nowhere. No server is contacted and everything the game sends is thrown away.
 */
public final class ReplaySession {
    private static final long BUDGET_NANOS = 25_000_000L;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Path file;
    private final ReplayIndex index;
    private final PlaybackClock clock;
    private EmbeddedChannel channel;
    private ReplayCursor cursor;
    private byte[] position;
    private boolean jump = true;
    private boolean catchingUp = true;
    private int pendingSeek = -1;
    private long lastNanos = System.nanoTime();

    private final ReplayCursor.Target target = new ReplayCursor.Target() {
        @Override
        public void packet(byte[] packet) {
            if (!channel.isOpen()) throw new IllegalStateException("Minecraft rejected the recording");
            channel.writeInbound(Unpooled.wrappedBuffer(packet));
        }

        @Override
        public void position(byte[] data) {
            position = data;
        }
    };

    ReplaySession(Path file, ReplayIndex index) {
        this.file = file;
        this.index = index;
        this.clock = new PlaybackClock(index.duration());
    }

    public PlaybackClock clock() {
        return clock;
    }

    /** True while the world is still being rebuilt up to the chosen time. */
    public boolean loading() {
        return catchingUp || pendingSeek >= 0;
    }

    public void seek(int millis) {
        pendingSeek = Math.max(0, Math.min(index.duration(), millis));
    }

    void open() throws IOException {
        cursor = new ReplayCursor(file);
        ClientConnection connection = new ClientConnection(NetworkSide.CLIENTBOUND);
        channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel created) {
                ChannelPipeline pipeline = created.pipeline();
                ClientConnection.addHandlers(pipeline, NetworkSide.CLIENTBOUND, false, null);
                connection.addFlowControlHandler(pipeline);
                if (pipeline.get("packet_handler") == null) pipeline.addLast("packet_handler", connection);
                // Recorded data is already split into packets and there is no socket to time out.
                for (String name : new String[]{"timeout", "splitter", "prepender"}) {
                    if (pipeline.get(name) != null) pipeline.remove(name);
                }
                pipeline.addBefore("packet_handler", "fidelio_filter", new Filter());
                pipeline.addFirst("fidelio_sink", new Sink());
            }
        });
        ClientLoginNetworkHandler handler = new ClientLoginNetworkHandler(connection, client, null,
                new TitleScreen(), false, null, status -> { }, null);
        connection.transitionInbound(LoginStates.S2C, handler);
        connection.transitionOutbound(LoginStates.C2S);
    }

    /** Called once per client tick. */
    void tick() throws Exception {
        if (pendingSeek >= 0) {
            int wanted = pendingSeek;
            pendingSeek = -1;
            boolean rewind = index.toRaw(wanted) < cursor.lastTime();
            clock.seek(wanted);
            catchingUp = true;
            jump = true;
            if (rewind) {
                // The world cannot run backwards, so it is rebuilt from the beginning.
                close();
                client.disconnect(new ReplayScreen(this));
                position = null;
                open();
            }
        }
        long now = System.nanoTime();
        double elapsed = Math.min(250, (now - lastNanos) / 1_000_000.0);
        lastNanos = now;
        if (!catchingUp) clock.advance(elapsed);
        catchingUp = !cursor.advance(index.toRaw(clock.position()), now + BUDGET_NANOS, target);
        channel.runPendingTasks();
        channel.checkException();
        if (!channel.isOpen()) throw new IllegalStateException("Minecraft closed the replay connection");
        applyCamera();
    }

    private void applyCamera() {
        if (client.player == null || client.interactionManager == null) return;
        if (client.interactionManager.getCurrentGameMode() != GameMode.SPECTATOR) {
            client.interactionManager.setGameMode(GameMode.SPECTATOR);
        }
        client.player.getAbilities().flying = true;
        client.player.setVelocity(0, 0, 0);
        if (position == null) return;
        ByteBuffer data = ByteBuffer.wrap(position);
        double x = data.getDouble();
        double y = data.getDouble();
        double z = data.getDouble();
        float yaw = data.getFloat();
        float pitch = data.getFloat();
        boolean far = client.player.squaredDistanceTo(x, y, z) > 64;
        // Turn the short way round.
        float turn = ((yaw - client.player.getYaw()) % 360 + 540) % 360 - 180;
        client.player.setPosition(x, y, z);
        client.player.setYaw(client.player.getYaw() + turn);
        client.player.setPitch(pitch);
        client.player.setHeadYaw(client.player.getYaw());
        client.player.setBodyYaw(client.player.getYaw());
        if (jump || far) {
            client.player.resetPosition();
            jump = false;
        }
    }

    /** Releases the file and connection. The caller leaves the world. */
    void close() {
        if (channel != null) {
            try {
                channel.finishAndReleaseAll();
            } catch (Exception ignored) {
                // a failed replay can report its error again here
            }
            channel = null;
        }
        if (cursor != null) {
            try {
                cursor.close();
            } catch (IOException ignored) {
                // nothing was written, so there is nothing to lose
            }
            cursor = null;
        }
    }

    /** Drops packets that would leave the replay, prompt the viewer or open game screens. */
    private static final class Filter extends ChannelInboundHandlerAdapter {
        @Override
        public void channelRead(ChannelHandlerContext context, Object packet) throws Exception {
            if (packet instanceof DisconnectS2CPacket || packet instanceof LoginDisconnectS2CPacket
                    || packet instanceof LoginHelloS2CPacket || packet instanceof ResourcePackSendS2CPacket
                    || packet instanceof ServerTransferS2CPacket || packet instanceof OpenScreenS2CPacket
                    || packet instanceof OpenHorseScreenS2CPacket || packet instanceof OpenWrittenBookS2CPacket
                    || packet instanceof SignEditorOpenS2CPacket || packet instanceof DeathMessageS2CPacket) {
                return;
            }
            super.channelRead(context, packet);
        }
    }

    private static final class Sink extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            ReferenceCountUtil.release(message);
            promise.setSuccess();
        }
    }
}

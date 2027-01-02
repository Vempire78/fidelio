package dev.fidelio.replay;

import dev.fidelio.view.ViewReplay;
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
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.DisconnectionInfo;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BundleS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.network.packet.s2c.play.ParticleS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldEventS2CPacket;
import net.minecraft.network.packet.s2c.play.GameJoinS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;

/**
 * Replays recorded packets through Minecraft's own network code, on a connection that
 * goes nowhere. No server is contacted and everything the game sends is thrown away.
 */
public final class ReplaySession {
    private static final Logger LOG = LoggerFactory.getLogger("Fidelio");
    private static final long BUDGET_NANOS = 25_000_000L;
    private static final long SEEK_BUDGET_NANOS = 80_000_000L;

    private final MinecraftClient client = MinecraftClient.getInstance();
    private final Path file;
    private final ReplayIndex index;
    private final PlaybackClock clock;
    private final ViewReplay view = new ViewReplay();
    private EmbeddedChannel channel;
    private ReplayCursor cursor;
    private byte[] position;
    // One recorded position is used per tick, which repeats the original movement evenly.
    private final ArrayDeque<byte[]> positions = new ArrayDeque<>();
    private boolean seeking = true;
    private double lastX;
    private double lastZ;
    private boolean jump = true;
    private boolean catchingUp = true;
    private int pendingSeek = -1;
    private int horizon; // the furthest goal that packets were skipped for
    private String lastPacket = "the start";
    private String failure;
    private int skipped;

    private final ReplayCursor.Target target = new ReplayCursor.Target() {
        @Override
        public void packet(byte[] packet) {
            if (failure == null && channel.isOpen()) channel.writeInbound(Unpooled.wrappedBuffer(packet));
            if (failure == null && !channel.isOpen()) failure = "Connection closed after " + lastPacket;
            if (failure != null) throw new IllegalStateException(failure);
        }

        @Override
        public void position(byte[] data) {
            if (seeking) positions.clear(); // only where we end up matters
            positions.add(data);
        }

        @Override
        public void view(int type, byte[] data) {
            view.accept(type, data);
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
        return seeking || pendingSeek >= 0;
    }

    /** How far the current seek has got, from 0 to 100. */
    public int progress() {
        if (cursor == null || pendingSeek >= 0) return 0;
        int goal = index.framesUntil(index.toRaw(clock.position()));
        return (int) Math.min(100, cursor.framesRead() * 100L / goal);
    }

    /** Packets that failed and were left out. */
    public int skipped() {
        return skipped;
    }

    public ViewReplay view() {
        return view;
    }

    public void seek(int millis) {
        pendingSeek = Math.max(0, Math.min(index.duration(), millis));
    }

    void open() throws IOException {
        lastPacket = "the start";
        failure = null;
        skipped = 0;
        view.reset();
        horizon = 0;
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
                pipeline.addBefore("packet_handler", "fidelio_dispatch", new Dispatcher(connection));
                pipeline.addFirst("fidelio_drain", new Drain());
                pipeline.addLast("fidelio_sink", new Sink());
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
            boolean rewind = index.toRaw(wanted) < Math.max(cursor.lastTime(), horizon);
            clock.seek(wanted);
            catchingUp = true;
            seeking = true;
            jump = true;
            if (rewind) {
                // The world cannot run backwards, so it is rebuilt from the beginning.
                close();
                client.disconnect(new ReplayScreen(this));
                position = null;
                positions.clear();
                open();
            }
        }
        long now = System.nanoTime();
        // One tick is 50 ms of the replay; the tick rate itself follows the chosen speed.
        if (!catchingUp) clock.step(50);
        long budget = seeking ? SEEK_BUDGET_NANOS : BUDGET_NANOS;
        cursor.skip(seeking ? index : null);
        if (seeking) horizon = index.toRaw(clock.position());
        catchingUp = !cursor.advance(index.toRaw(clock.position()), now + budget, target);
        channel.runPendingTasks();
        channel.checkException();
        if (failure != null) throw new IllegalStateException(failure);
        if (!channel.isOpen()) throw new IllegalStateException("Connection closed after " + lastPacket);
        if (seeking && !catchingUp) {
            seeking = false;
            jump = true;
            client.inGameHud.clearTitle();
        }
        if (!seeking) applyCamera();
        view.apply(client, seeking);
    }

    private void applyCamera() {
        if (client.player == null || client.interactionManager == null) return;
        // Old recordings have no hand or items to show, so they are watched as a spectator.
        if (!index.hasView && client.interactionManager.getCurrentGameMode() != GameMode.SPECTATOR) {
            client.interactionManager.setGameMode(GameMode.SPECTATOR);
        }
        if (!view.animated()) client.player.getAbilities().flying = true;
        client.player.setVelocity(0, 0, 0);
        if (jump) {
            if (!positions.isEmpty()) position = positions.peekLast();
            positions.clear();
        } else {
            while (positions.size() > 4) positions.poll(); // do not fall behind
            if (!positions.isEmpty()) position = positions.poll();
        }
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
        if (!view.animated()) {
            client.player.setHeadYaw(client.player.getYaw());
            client.player.setBodyYaw(client.player.getYaw());
        }
        if (jump || far) {
            client.player.resetPosition();
            jump = false;
        } else if (view.animated()) {
            bob(x - lastX, z - lastZ);
        }
        lastX = x;
        lastZ = z;
    }

    /** Vanilla sways the view by how far the player walked; a placed player must be told. */
    private void bob(double dx, double dz) {
        float moved = (float) Math.sqrt(dx * dx + dz * dz);
        float stride = client.player.isOnGround() && !client.player.isSwimming() ? Math.min(0.1f, moved) : 0;
        client.player.strideDistance = client.player.lastStrideDistance
                + (stride - client.player.lastStrideDistance) * 0.4f;
        client.player.distanceMoved = client.player.lastDistanceMoved + moved * 0.6f;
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

    /**
     * Applies each packet here instead of in ClientConnection, which closes the whole
     * connection on any error. That lets one bad packet be skipped and named.
     */
    private final class Dispatcher extends ChannelInboundHandlerAdapter {
        private final ClientConnection connection;

        Dispatcher(ClientConnection connection) {
            this.connection = connection;
        }

        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            if (message instanceof Packet<?> packet) apply(connection, packet);
            else ReferenceCountUtil.release(message);
        }

        /** Decoding errors arrive here. The data stream cannot be trusted after one. */
        @Override
        public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
            LOG.error("Replay could not decode a packet after {}", lastPacket, cause);
            failure = "Could not read the packet after " + lastPacket + ": " + describe(cause);
        }
    }

    @SuppressWarnings("unchecked")
    private void apply(ClientConnection connection, Packet<?> packet) {
        if (failure != null) return;
        if (packet instanceof BundleS2CPacket bundle) {
            for (Packet<?> inner : bundle.getPackets()) apply(connection, inner);
            return;
        }
        // These would leave the replay, prompt the viewer or open game screens.
        if (packet instanceof DisconnectS2CPacket || packet instanceof LoginDisconnectS2CPacket
                || packet instanceof LoginHelloS2CPacket || packet instanceof ResourcePackSendS2CPacket
                || packet instanceof ServerTransferS2CPacket || packet instanceof OpenScreenS2CPacket
                || packet instanceof OpenHorseScreenS2CPacket || packet instanceof OpenWrittenBookS2CPacket
                || packet instanceof SignEditorOpenS2CPacket || packet instanceof DeathMessageS2CPacket) {
            return;
        }
        // Effects that already happened must not all burst out while seeking.
        if (seeking && (packet instanceof PlaySoundS2CPacket || packet instanceof PlaySoundFromEntityS2CPacket
                || packet instanceof ParticleS2CPacket || packet instanceof WorldEventS2CPacket
                || packet instanceof ExplosionS2CPacket || packet instanceof TitleS2CPacket)) {
            return;
        }
        lastPacket = String.valueOf(packet.getPacketType());
        PacketListener listener = connection.getPacketListener();
        boolean essential = !(listener instanceof ClientPlayNetworkHandler)
                || packet instanceof GameJoinS2CPacket || packet instanceof PlayerRespawnS2CPacket;
        try {
            ((Packet<PacketListener>) packet).apply(listener);
        } catch (Exception | LinkageError | AssertionError e) {
            skipped++;
            if (skipped <= 10) LOG.error("Replay failed to apply {}", lastPacket, e);
            if (essential || skipped > 500) failure = "Failed at " + lastPacket + ": " + describe(e);
        }
        if (failure == null && !connection.isOpen()) {
            DisconnectionInfo info = connection.getDisconnectionInfo();
            failure = "Closed by " + lastPacket + (info == null ? "" : ": " + info.reason().getString());
            LOG.error("Replay connection closed: {}", failure);
        }
    }

    private static String describe(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause.getClass().getSimpleName() + " " + cause.getMessage();
    }

    /** Nothing is ever sent: packets are dropped before they reach the encoder. */
    private static final class Sink extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            if (message instanceof Packet<?>) {
                promise.setSuccess();
            } else {
                context.write(message, promise);
            }
        }
    }

    /** Releases whatever is left at the network end of the pipeline. */
    private static final class Drain extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            ReferenceCountUtil.release(message);
            promise.setSuccess();
        }
    }
}

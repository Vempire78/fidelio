package dev.fidelio.capture;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;

/** Copies each incoming packet (after decompression) without consuming it. */
public final class CaptureHandler extends ChannelInboundHandlerAdapter {
    private final Recorder recorder;

    public CaptureHandler(Recorder recorder) {
        this.recorder = recorder;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        if (message instanceof ByteBuf buffer && recorder.owner() == this) {
            recorder.write(this, Recorder.PACKET, ByteBufUtil.getBytes(buffer));
        }
        super.channelRead(context, message);
    }

    @Override
    public void channelInactive(ChannelHandlerContext context) throws Exception {
        recorder.stop(this);
        super.channelInactive(context);
    }
}

package dev.fidelio.view;

import java.nio.ByteBuffer;

/** Everything Minecraft needs to animate the player, sampled once per tick. */
public record AnimState(int flags, int pose, int swingTicks, int useTicks, float bodyYaw, float headYaw,
                        int attacks, int breakStage, long breakPos) {
    public static final int ON_GROUND = 1;
    public static final int SNEAK = 2;
    public static final int SPRINT = 4;
    public static final int SWIM = 8;
    public static final int SWINGING = 16;
    public static final int SWING_OFF_HAND = 32;
    public static final int USING = 64;
    public static final int USE_OFF_HAND = 128;
    public static final int FLYING = 256;
    private static final int BYTES = 24;

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    public byte[] encode() {
        return ByteBuffer.allocate(BYTES).putShort((short) flags).put((byte) pose).put((byte) swingTicks)
                .putShort((short) useTicks).putFloat(bodyYaw).putFloat(headYaw).put((byte) attacks)
                .put((byte) breakStage).putLong(breakPos).array();
    }

    /** Returns null if the data is not a whole state. */
    public static AnimState decode(byte[] data) {
        if (data.length != BYTES) return null;
        ByteBuffer in = ByteBuffer.wrap(data);
        return new AnimState(in.getShort() & 0xFFFF, in.get(), in.get(), in.getShort(), in.getFloat(),
                in.getFloat(), in.get(), in.get(), in.getLong());
    }
}

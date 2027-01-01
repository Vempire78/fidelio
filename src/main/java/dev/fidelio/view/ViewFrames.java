package dev.fidelio.view;

/** Frame types for what the player saw. Older versions of Fidelio ignore them. */
public final class ViewFrames {
    /** byte hand */
    public static final int SWING = 6;
    /** byte game mode, byte selected slot, byte flags, byte perspective */
    public static final int STATE = 7;
    /** byte count, then (byte slot, item stack) for each changed inventory slot */
    public static final int ITEMS = 8;
    /** boolean open; if open: size, title, slots with their items, carried item */
    public static final int GUI = 9;
    /** short x, short y from the corner of the open inventory */
    public static final int CURSOR = 10;

    /** An encoded AnimState */
    public static final int ANIM = 11;

    public static final int HUD_HIDDEN = 1;
    public static final int USING_ITEM = 2;
    public static final int OFF_HAND = 4;

    public static boolean is(int type) {
        return type >= SWING && type <= ANIM;
    }

    private ViewFrames() {}
}

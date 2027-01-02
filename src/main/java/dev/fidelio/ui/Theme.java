package dev.fidelio.ui;

import dev.fidelio.config.FidelioConfig;
import net.minecraft.client.gui.DrawContext;

/** Shared colours and shapes for Fidelio screens. */
public final class Theme {
    static final String[] NAMES = {"Violet", "Purple", "Indigo", "Magenta"};
    private static final int[] ACCENTS = {0x8B5CF6, 0xA855F7, 0x6366F1, 0xD946EF};

    public static int accent(FidelioConfig config) {
        return 0xFF000000 | ACCENTS[config.accent];
    }

    public static int background(FidelioConfig config) {
        return (config.opacity * 255 / 100) << 24 | 0x140A22;
    }

    /** Rectangle with 2px rounded corners. */
    public static void round(DrawContext context, int x, int y, int w, int h, int color) {
        context.fill(x + 2, y, x + w - 2, y + 1, color);
        context.fill(x + 1, y + 1, x + w - 1, y + 2, color);
        context.fill(x, y + 2, x + w, y + h - 2, color);
        context.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, color);
        context.fill(x + 2, y + h - 1, x + w - 2, y + h, color);
    }

    private Theme() {}
}

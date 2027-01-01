package dev.fidelio.replay;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.Locale;

/** Playback controls along the bottom of the screen. The world stays visible. */
final class ReplayScreen extends Screen {
    private final ReplaySession session;
    private ButtonWidget play;
    private ButtonWidget speed;
    private boolean dragging;
    private double dragPart;

    ReplayScreen(ReplaySession session) {
        super(Text.literal("Fidelio Replay"));
        this.session = session;
    }

    private int panelWidth() {
        return Math.min(420, width - 12);
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    @Override
    protected void init() {
        int step = (panelWidth() - 8) / 6;
        int x = left() + 4;
        int y = height - 26;
        play = add("Pause", x, y, step, () -> session.clock().togglePause());
        add("-10s", x + step, y, step, () -> session.seek(session.clock().position() - 10_000));
        add("+10s", x + 2 * step, y, step, () -> session.seek(session.clock().position() + 10_000));
        speed = add("1x", x + 3 * step, y, step, () -> session.clock().nextSpeed(1));
        add("Hide", x + 4 * step, y, step, Replays::hideControls);
        add("Stop", x + 5 * step, y, step, Replays::stop);
        tick();
    }

    private ButtonWidget add(String label, int x, int y, int step, Runnable action) {
        return addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> {
            action.run();
            setFocused(null);
        }).dimensions(x, y, step - 2, 20).build());
    }

    @Override
    public void tick() {
        play.setMessage(Text.literal(session.clock().paused() ? "Play" : "Pause"));
        float value = session.clock().speed();
        speed.setMessage(Text.literal((value == (int) value ? Integer.toString((int) value) : Float.toString(value)) + "x"));
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        if (session.loading()) cover(context, session); // behind the controls
        context.fill(left(), height - 54, left() + panelWidth(), height - 2, 0xC0140A22);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        tick(); // no ticks happen while paused, so the labels are refreshed here too
        super.render(context, mouseX, mouseY, delta);
        PlaybackClock clock = session.clock();
        int x = left() + 8;
        int w = panelWidth() - 16;
        int shown = dragging ? (int) (dragPart * clock.duration()) : clock.position();
        int filled = clock.duration() == 0 ? 0 : (int) ((long) w * shown / clock.duration());
        context.fill(x, height - 36, x + w, height - 32, 0xFF4B4459);
        context.fill(x, height - 36, x + filled, height - 32, 0xFF8B5CF6);
        context.fill(x + filled - 2, height - 39, x + filled + 2, height - 29, 0xFFFFFFFF);
        context.drawTextWithShadow(textRenderer, time(shown) + " / " + time(clock.duration()), x, height - 49, 0xFFFFFFFF);
        if (session.skipped() > 0) {
            context.drawTextWithShadow(textRenderer, "Skipped: " + session.skipped(), x, height - 64, 0xFFFBBF24);
        }

    }

    /** Hides the world while it is being rebuilt. */
    static void cover(DrawContext context, ReplaySession session) {
        MinecraftClient game = MinecraftClient.getInstance();
        int w = game.getWindow().getScaledWidth();
        int h = game.getWindow().getScaledHeight();
        context.fill(0, 0, w, h, 0xFF0C0614);
        context.drawCenteredTextWithShadow(game.textRenderer,
                "Seeking... " + session.progress() + "%", w / 2, h / 2 - 4, 0xFFC4B5FD);
    }

    private static String time(int millis) {
        return String.format(Locale.ROOT, "%d:%02d", millis / 60_000, millis / 1000 % 60);
    }

    private void drag(double mouseX) {
        dragPart = Math.max(0, Math.min(1, (mouseX - left() - 8) / (panelWidth() - 16)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= height - 42 && mouseY < height - 27
                && mouseX >= left() && mouseX < left() + panelWidth()) {
            dragging = true;
            drag(mouseX);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (dragging) {
            drag(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging) {
            dragging = false;
            session.seek((int) (dragPart * session.clock().duration()));
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /** Space plays or pauses; left and right skip five seconds. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 32) session.clock().togglePause();
        else if (keyCode == 263) session.seek(session.clock().position() - 5_000);
        else if (keyCode == 262) session.seek(session.clock().position() + 5_000);
        else return super.keyPressed(keyCode, scanCode, modifiers);
        return true;
    }

    @Override
    public void close() {
        Replays.hideControls();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}

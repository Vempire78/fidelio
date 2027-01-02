package dev.fidelio.replay;

import dev.fidelio.config.FidelioConfig;
import dev.fidelio.ui.Theme;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.Locale;

/**
 * The player bar, at the top so the hotbar and health stay visible. It fades out of the way
 * while playing; a tap brings it back.
 */
final class ReplayScreen extends Screen {
    private static final int BUTTONS = 7;
    private static final int BAR_Y = 4;
    private static final int BAR_H = 46;
    private static final long IDLE_MILLIS = 3_000;

    private final ReplaySession session;
    private long lastTouch = System.currentTimeMillis();
    private boolean dragging;
    private double dragPart;

    ReplayScreen(ReplaySession session) {
        super(Text.literal("Fidelio Replay"));
        this.session = session;
    }

    private int panelWidth() {
        return Math.min(360, width - 12);
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private boolean shown() {
        return dragging || session.loading() || session.clock().paused()
                || System.currentTimeMillis() - lastTouch < IDLE_MILLIS;
    }

    private void touch() {
        lastTouch = System.currentTimeMillis();
    }

    private String label(int button) {
        PlaybackClock clock = session.clock();
        return switch (button) {
            case 0 -> clock.paused() ? "Play" : "Pause";
            case 1 -> "-10s";
            case 2 -> "+10s";
            case 3 -> (clock.speed() == (int) clock.speed()
                    ? Integer.toString((int) clock.speed()) : Float.toString(clock.speed())) + "x";
            case 4 -> session.view().cameraName();
            case 5 -> "Hide";
            default -> "Stop";
        };
    }

    private void press(int button) {
        PlaybackClock clock = session.clock();
        switch (button) {
            case 0 -> clock.togglePause();
            case 1 -> session.seek(clock.position() - 10_000);
            case 2 -> session.seek(clock.position() + 10_000);
            case 3 -> clock.nextSpeed(1);
            case 4 -> session.view().nextCamera();
            case 5 -> Replays.hideControls();
            default -> Replays.stop();
        }
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        if (session.loading()) cover(context, session); // never blur or darken the replay
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        if (!shown()) return;
        PlaybackClock clock = session.clock();
        FidelioConfig config = Replays.config();
        int accent = Theme.accent(config);
        int left = left();
        Theme.round(context, left, BAR_Y, panelWidth(), BAR_H, Theme.background(config));

        int x = left + 8;
        int w = panelWidth() - 16;
        int now = dragging ? (int) (dragPart * clock.duration()) : clock.position();
        int filled = clock.duration() == 0 ? 0 : (int) ((long) w * now / clock.duration());
        context.drawTextWithShadow(textRenderer, time(now), x, BAR_Y + 5, 0xFFFFFFFF);
        String total = time(clock.duration());
        context.drawTextWithShadow(textRenderer, total, x + w - textRenderer.getWidth(total), BAR_Y + 5, 0xFFB8A9CC);
        context.fill(x, BAR_Y + 18, x + w, BAR_Y + 21, 0xFF4B4459);
        context.fill(x, BAR_Y + 18, x + filled, BAR_Y + 21, accent);
        Theme.round(context, x + filled - 3, BAR_Y + 15, 7, 9, 0xFFFFFFFF);

        int step = (panelWidth() - 8) / BUTTONS;
        for (int i = 0; i < BUTTONS; i++) {
            int bx = left + 4 + i * step;
            boolean hover = mouseX >= bx && mouseX < bx + step - 2 && mouseY >= BAR_Y + 27 && mouseY < BAR_Y + 43;
            Theme.round(context, bx, BAR_Y + 27, step - 2, 16,
                    hover || i == 0 ? 0xC0000000 | accent & 0xFFFFFF : 0x40FFFFFF);
            context.drawCenteredTextWithShadow(textRenderer, label(i), bx + (step - 2) / 2, BAR_Y + 31, 0xFFFFFFFF);
        }
    }

    /** Hides the world while it is being rebuilt. */
    static void cover(DrawContext context, ReplaySession session) {
        MinecraftClient game = MinecraftClient.getInstance();
        int w = game.getWindow().getScaledWidth();
        int h = game.getWindow().getScaledHeight();
        context.fill(0, 0, w, h, 0xFF0C0614);
        int percent = session.progress();
        context.drawCenteredTextWithShadow(game.textRenderer, "Preparing replay  " + percent + "%",
                w / 2, h / 2 - 14, 0xFFE9D5FF);
        context.fill(w / 2 - 80, h / 2, w / 2 + 80, h / 2 + 4, 0xFF4B4459);
        context.fill(w / 2 - 80, h / 2, w / 2 - 80 + 160 * percent / 100, h / 2 + 4,
                Theme.accent(Replays.config()));
    }

    private static String time(int millis) {
        return String.format(Locale.ROOT, "%d:%02d", millis / 60_000, millis / 1000 % 60);
    }

    private void drag(double mouseX) {
        dragPart = Math.max(0, Math.min(1, (mouseX - left() - 8) / (panelWidth() - 16)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        boolean wasShown = shown();
        touch();
        if (button != 0 || !wasShown) return true; // the first tap only shows the bar
        if (mouseX < left() || mouseX >= left() + panelWidth()) return true;
        if (mouseY >= BAR_Y + 12 && mouseY < BAR_Y + 26) {
            dragging = true;
            drag(mouseX);
        } else if (mouseY >= BAR_Y + 27 && mouseY < BAR_Y + 44) {
            int index = (int) (mouseX - left() - 4) / ((panelWidth() - 8) / BUTTONS);
            if (index >= 0 && index < BUTTONS) press(index);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (!dragging) return false;
        touch();
        drag(mouseX);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (!dragging) return false;
        dragging = false;
        touch();
        session.seek((int) (dragPart * session.clock().duration()));
        return true;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (mouseY < BAR_Y + BAR_H + 10) touch();
    }

    /** Space plays or pauses, left and right skip five seconds, V changes the camera. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        touch();
        if (keyCode == 32) session.clock().togglePause();
        else if (keyCode == 263) session.seek(session.clock().position() - 5_000);
        else if (keyCode == 262) session.seek(session.clock().position() + 5_000);
        else if (keyCode == 86) session.view().nextCamera();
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

package dev.fidelio.ui;

import dev.fidelio.capture.Recorder;
import dev.fidelio.config.FidelioConfig;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;

/** Record, or Save / Pause / Discard, in a column to the right of the pause menu. */
public final class PauseControls {
    private enum Icon { RECORD, SAVE, PAUSE, RESUME, DISCARD, BUSY }

    private static final class IconButton extends ButtonWidget {
        private final FidelioConfig config;
        private Icon icon;

        IconButton(FidelioConfig config, Icon icon, PressAction action) {
            super(0, 0, 20, 20, Text.empty(), action, DEFAULT_NARRATION_SUPPLIER);
            this.config = config;
            show(icon, label(icon));
        }

        void show(Icon next, String label) {
            if (icon == next && getMessage().getString().equals(label)) return;
            icon = next;
            setMessage(Text.literal(label));
            setTooltip(Tooltip.of(Text.literal(label)));
        }

        private static String label(Icon icon) {
            return switch (icon) {
                case RECORD -> "Start recording";
                case SAVE -> "Save recording";
                case PAUSE -> "Pause recording";
                case RESUME -> "Resume recording";
                case DISCARD -> "Discard recording";
                case BUSY -> "Saving...";
            };
        }

        @Override
        public void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
            int x = getX();
            int y = getY();
            boolean hover = active && isSelected();
            Theme.round(context, x, y, 20, 20, hover ? 0xFFD8B4FE : Theme.accent(config));
            Theme.round(context, x + 1, y + 1, 18, 18, hover ? 0xFF3B1D63 : 0xF0180C2A);
            int white = active ? 0xFFFFFFFF : 0xFF77708A;
            switch (icon) {
                case RECORD -> Theme.round(context, x + 6, y + 6, 8, 8, active ? 0xFFEF4444 : white);
                case SAVE -> { // tick
                    for (int i = 0; i < 3; i++) context.fill(x + 5 + i, y + 9 + i, x + 7 + i, y + 11 + i, 0xFF4ADE80);
                    for (int i = 0; i < 6; i++) context.fill(x + 8 + i, y + 11 - i, x + 10 + i, y + 13 - i, 0xFF4ADE80);
                }
                case PAUSE -> {
                    context.fill(x + 6, y + 5, x + 9, y + 15, white);
                    context.fill(x + 11, y + 5, x + 14, y + 15, white);
                }
                case RESUME -> { // play triangle
                    for (int i = 0; i < 5; i++) context.fill(x + 7 + i, y + 5 + i, x + 8 + i, y + 15 - i, white);
                }
                case DISCARD -> { // cross
                    for (int i = 0; i < 9; i++) {
                        context.fill(x + 5 + i, y + 5 + i, x + 7 + i, y + 6 + i, 0xFFF87171);
                        context.fill(x + 13 - i, y + 5 + i, x + 15 - i, y + 6 + i, 0xFFF87171);
                    }
                }
                case BUSY -> {
                    for (int i = 0; i < 3; i++) context.fill(x + 5 + i * 4, y + 9, x + 7 + i * 4, y + 11, white);
                }
            }
        }
    }

    public static void register(Recorder recorder, FidelioConfig config) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof GameMenuScreen)) return;
            IconButton main = new IconButton(config, Icon.RECORD, b -> {
                // The first slot is Record while idle and Save while recording.
                if (recorder.state() == Recorder.State.IDLE) recorder.record();
                else recorder.saveAsync();
            });
            IconButton pause = new IconButton(config, Icon.PAUSE, b -> {
                if (!recorder.pause()) recorder.resume();
            });
            IconButton discard = new IconButton(config, Icon.DISCARD, b -> confirmDiscard(screen, recorder));
            main.visible = false;
            pause.visible = false;
            discard.visible = false;
            Screens.getButtons(screen).add(main);
            Screens.getButtons(screen).add(pause);
            Screens.getButtons(screen).add(discard);
            ScreenEvents.beforeRender(screen).register((current, context, mouseX, mouseY, delta) ->
                    update(current, recorder, main, pause, discard));
        });
    }

    private static void update(Screen screen, Recorder recorder,
                               IconButton main, IconButton pause, IconButton discard) {
        ClickableWidget back = null;
        for (ClickableWidget widget : Screens.getButtons(screen)) {
            if (widget.getMessage().equals(Text.translatable("menu.returnToGame"))) {
                back = widget;
                break;
            }
        }
        if (back == null) return;
        int x = back.getX() + back.getWidth() + 5;
        int y = back.getY() + 24;
        main.setPosition(x, y);
        pause.setPosition(x, y + 22);
        discard.setPosition(x, y + 44);

        Recorder.State state = recorder.state();
        boolean running = state == Recorder.State.RECORDING || state == Recorder.State.PAUSED;
        // Saving stays on the screen until the file is written.
        main.visible = true;
        pause.visible = running;
        discard.visible = running;
        main.active = running || (state == Recorder.State.IDLE && recorder.available());
        if (state == Recorder.State.SAVING) {
            main.show(Icon.BUSY, "Saving...");
        } else if (running) {
            main.show(Icon.SAVE, "Save recording");
        } else {
            main.show(Icon.RECORD, recorder.available() ? "Start recording" : "Recording needs a multiplayer server");
        }
        boolean paused = state == Recorder.State.PAUSED;
        pause.show(paused ? Icon.RESUME : Icon.PAUSE, paused ? "Resume recording" : "Pause recording");
    }

    private static void confirmDiscard(Screen menu, Recorder recorder) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.setScreen(new ConfirmScreen(yes -> {
            if (yes) recorder.discard();
            client.setScreen(menu);
        }, Text.literal("Discard this recording?"),
                Text.literal("The unsaved recording cannot be recovered. Saved ones are kept.")));
    }

    private PauseControls() {}
}

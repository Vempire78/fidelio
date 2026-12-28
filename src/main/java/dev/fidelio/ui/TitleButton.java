package dev.fidelio.ui;

import dev.fidelio.config.FidelioConfig;
import dev.fidelio.storage.RecordingLibrary;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;

/** Camera button on the title screen, left of the Realms / Mods column. */
public final class TitleButton extends ButtonWidget {
    private TitleButton(int x, int y, PressAction action) {
        super(x, y, 20, 20, Text.literal("Fidelio recordings"), action, DEFAULT_NARRATION_SUPPLIER);
    }

    public static void register(RecordingLibrary library, FidelioConfig config) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof TitleScreen)) return;
            TitleButton button = new TitleButton(width / 2 - 124, height / 4 + 96,
                    pressed -> MinecraftClient.getInstance().setScreen(new RecordingsScreen(screen, library, config)));
            Screens.getButtons(screen).add(button);
            // Other mods move the menu buttons, so follow the Realms button.
            ScreenEvents.beforeRender(screen).register((current, context, mouseX, mouseY, delta) -> {
                for (ClickableWidget widget : Screens.getButtons(current)) {
                    if (widget.getMessage().equals(Text.translatable("menu.online"))) {
                        button.setPosition(widget.getX() - 24, widget.getY() + 6);
                        break;
                    }
                }
            });
        });
    }

    @Override
    public void renderWidget(DrawContext context, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        context.fill(x, y, x + 20, y + 20, isSelected() ? 0xF0402063 : 0xE0201033);
        context.drawBorder(x, y, 20, 20, isSelected() ? 0xFFD0A8FF : 0xFF8B5CF6);
        context.fill(x + 7, y + 4, x + 12, y + 6, 0xFFFFFFFF);    // viewfinder
        context.fill(x + 3, y + 6, x + 17, y + 16, 0xFFFFFFFF);   // body
        context.fill(x + 7, y + 8, x + 13, y + 14, 0xFF4C1D95);   // lens
        context.fill(x + 9, y + 10, x + 11, y + 12, 0xFFC4B5FD);  // glint
        context.fill(x + 14, y + 7, x + 16, y + 9, 0xFFEF4444);   // record dot
    }
}

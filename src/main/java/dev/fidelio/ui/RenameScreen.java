package dev.fidelio.ui;

import dev.fidelio.storage.RecordingInfo;
import dev.fidelio.storage.RecordingLibrary;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.io.IOException;

final class RenameScreen extends Screen {
    private final Screen parent;
    private final RecordingLibrary library;
    private final RecordingInfo info;
    private String name;
    private String error = "";

    RenameScreen(Screen parent, RecordingLibrary library, RecordingInfo info) {
        super(Text.literal("Rename recording"));
        this.parent = parent;
        this.library = library;
        this.info = info;
        this.name = info.file().getFileName().toString().replaceFirst("\\.fdl(\\.part)?$", "");
    }

    @Override
    protected void init() {
        TextFieldWidget field = new TextFieldWidget(textRenderer, width / 2 - 100, height / 3, 200, 20, title);
        field.setMaxLength(64);
        field.setText(name);
        field.setChangedListener(text -> name = text);
        addDrawableChild(field);
        addDrawableChild(ButtonWidget.builder(Text.literal("Save"), b -> {
            try {
                library.rename(info, name);
                close();
            } catch (IOException e) {
                error = e.getMessage();
            }
        }).dimensions(width / 2 - 100, height / 3 + 28, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Cancel"), b -> close())
                .dimensions(width / 2 + 2, height / 3 + 28, 98, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, height / 3 - 16, 0xFFD8B4FE);
        context.drawCenteredTextWithShadow(textRenderer, error, width / 2, height / 3 + 56, 0xFFF87171);
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }
}

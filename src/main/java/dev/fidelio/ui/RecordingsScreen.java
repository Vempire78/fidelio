package dev.fidelio.ui;

import dev.fidelio.config.FidelioConfig;
import dev.fidelio.replay.Replays;
import dev.fidelio.storage.RecordingInfo;
import dev.fidelio.storage.RecordingLibrary;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public final class RecordingsScreen extends Screen {
    private static final int ROW = 36;
    private static final int TOP = 48;
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private enum Sort { DATE, SIZE, LENGTH }

    private final Screen parent;
    private final RecordingLibrary library;
    private final FidelioConfig config;
    private List<RecordingInfo> all = List.of();
    private final List<RecordingInfo> shown = new ArrayList<>();
    private RecordingInfo selected;
    private Sort sort = Sort.DATE;
    private String search = "";
    private String status = "";
    private boolean exporting;
    private double scroll;
    private ButtonWidget play;
    private ButtonWidget rename;
    private ButtonWidget export;
    private ButtonWidget delete;

    public RecordingsScreen(Screen parent, RecordingLibrary library, FidelioConfig config) {
        super(Text.literal("Fidelio Recordings"));
        this.parent = parent;
        this.library = library;
        this.config = config;
    }

    private int panelWidth() {
        return Math.min(360, width - 124);
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private int bottom() {
        return height - 62;
    }

    @Override
    protected void init() {
        int left = left();
        int panel = panelWidth();
        sort = Sort.values()[config.sort];
        TextFieldWidget field = new TextFieldWidget(textRenderer, left, 22, panel - 96, 20, Text.literal("Search"));
        field.setPlaceholder(Text.literal("Search..."));
        field.setText(search);
        field.setChangedListener(text -> {
            search = text;
            scroll = 0;
            filter();
        });
        addDrawableChild(field);
        addDrawableChild(ButtonWidget.builder(Text.literal("Sort: " + sort.name().toLowerCase(Locale.ROOT)), button -> {
            sort = Sort.values()[(sort.ordinal() + 1) % Sort.values().length];
            config.sort = sort.ordinal();
            try {
                config.save();
            } catch (IOException e) {
                status = "Could not save settings";
            }
            button.setMessage(Text.literal("Sort: " + sort.name().toLowerCase(Locale.ROOT)));
            filter();
        }).dimensions(left + panel - 92, 22, 92, 20).build());

        int third = (panel - 8) / 3;
        int half = (panel - 4) / 2;
        rename = addDrawableChild(ButtonWidget.builder(Text.literal("Rename"), b -> {
            if (selected != null) client.setScreen(new RenameScreen(this, library, selected));
        }).dimensions(left, height - 48, third, 20).build());
        export = addDrawableChild(ButtonWidget.builder(Text.literal("Export copy"), b -> exportSelected())
                .dimensions(left + third + 4, height - 48, third, 20).build());
        delete = addDrawableChild(ButtonWidget.builder(Text.literal("Delete"), b -> confirmDelete())
                .dimensions(left + 2 * (third + 4), height - 48, third, 20).build());
        play = addDrawableChild(ButtonWidget.builder(Text.literal("Play"), b -> {
            if (selected != null) Replays.open(selected.file(), this, message -> status = message);
        }).dimensions(left, height - 24, half, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Back"), b -> close())
                .dimensions(left + half + 4, height - 24, half, 20).build());
        int optionsX = left + panel + Math.min(18, left - 52);
        addDrawableChild(ButtonWidget.builder(Text.literal("Options"),
                        b -> client.setScreen(new OptionsScreen(this, library, config)))
                .dimensions(optionsX, height - 38, Math.min(74, width - optionsX - 2), 20).build());
        reload();
    }

    private void reload() {
        try {
            all = library.list();
        } catch (IOException e) {
            all = List.of();
            status = "Could not read recordings: " + e.getMessage();
        }
        filter();
    }

    private void filter() {
        String query = search.toLowerCase(Locale.ROOT);
        shown.clear();
        for (RecordingInfo info : all) {
            if (name(info).toLowerCase(Locale.ROOT).contains(query)) shown.add(info);
        }
        Comparator<RecordingInfo> order = switch (sort) {
            case DATE -> Comparator.comparingLong(RecordingInfo::startedAt);
            case SIZE -> Comparator.comparingLong(RecordingInfo::sizeBytes);
            case LENGTH -> Comparator.comparingInt(RecordingInfo::durationMs);
        };
        shown.sort(order.reversed());
        if (!shown.contains(selected)) selected = null;
        clampScroll();
        updateButtons();
    }

    private void updateButtons() {
        boolean usable = selected != null && !exporting;
        play.active = usable && selected.status() == RecordingInfo.Status.COMPLETE;
        rename.active = usable;
        export.active = usable;
        delete.active = usable;
    }

    private static String name(RecordingInfo info) {
        return info.file().getFileName().toString();
    }

    private void exportSelected() {
        if (selected == null || exporting) return;
        RecordingInfo info = selected;
        Path folder = client.runDirectory.toPath().resolve("fidelio/exports");
        exporting = true;
        status = "Exporting...";
        updateButtons();
        // Copy off the game thread so large files do not freeze the menu.
        CompletableFuture.supplyAsync(() -> {
            try {
                return "Saved to fidelio/exports/" + library.export(info, folder).getFileName();
            } catch (IOException e) {
                return "Export failed: " + e.getMessage();
            }
        }).thenAccept(result -> client.execute(() -> {
            exporting = false;
            status = result;
            updateButtons();
        }));
    }

    private void confirmDelete() {
        if (selected == null) return;
        RecordingInfo info = selected;
        client.setScreen(new ConfirmScreen(yes -> {
            String result = "";
            if (yes) {
                try {
                    library.delete(info);
                    result = "Deleted";
                } catch (IOException e) {
                    result = "Delete failed: " + e.getMessage();
                }
            }
            status = result;
            client.setScreen(this);
        }, Text.literal("Delete this recording?"), Text.literal(name(info))));
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        int left = left();
        int panel = panelWidth();
        context.fill(left - 6, 4, left + panel + 6, height - 1, Theme.background(config));
        context.drawBorder(left - 6, 4, panel + 12, height - 5, Theme.accent(config));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int left = left();
        int panel = panelWidth();
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 10, 0xFFD8B4FE);
        context.enableScissor(left, TOP, left + panel, bottom());
        for (int i = 0; i < shown.size(); i++) {
            int y = TOP + i * ROW - (int) scroll;
            if (y + ROW < TOP || y > bottom()) continue;
            RecordingInfo info = shown.get(i);
            context.fill(left, y, left + panel, y + ROW - 2, info.equals(selected) ? 0xA0000000 | Theme.accent(config) & 0xFFFFFF : 0x80241238);
            context.drawTextWithShadow(textRenderer, name(info), left + 6, y + 4, 0xFFFFFFFF);
            String when = info.startedAt() == 0 ? "Unknown date" : DATE.format(Instant.ofEpochMilli(info.startedAt()));
            context.drawTextWithShadow(textRenderer, when, left + 6, y + 14, 0xFFB8A9CC);
            int seconds = info.durationMs() / 1000;
            String details = info.status() == RecordingInfo.Status.COMPLETE
                    ? String.format(Locale.ROOT, "%d:%02d  %.1f MB", seconds / 60, seconds % 60, info.sizeBytes() / 1048576.0)
                    : String.format(Locale.ROOT, "%s  %.1f MB", info.status(), info.sizeBytes() / 1048576.0);
            context.drawTextWithShadow(textRenderer, details, left + 6, y + 24, 0xFFB8A9CC);
        }
        if (shown.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, "No recordings found", width / 2, TOP + 12, 0xFFB8A9CC);
        }
        context.disableScissor();
        context.drawCenteredTextWithShadow(textRenderer, status, width / 2, bottom() + 3, 0xFFC4B5FD);
    }

    private boolean inList(double x, double y) {
        return x >= left() && x < left() + panelWidth() && y >= TOP && y < bottom();
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(scroll, shown.size() * ROW - (bottom() - TOP)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (inList(mouseX, mouseY)) {
            int index = (int) ((mouseY - TOP + scroll) / ROW);
            if (index >= 0 && index < shown.size()) {
                selected = shown.get(index);
                updateButtons();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (inList(mouseX, mouseY)) {
            scroll -= deltaY;
            clampScroll();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll -= vertical * ROW / 2;
        clampScroll();
        return true;
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }
}

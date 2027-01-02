package dev.fidelio.ui;

import dev.fidelio.config.FidelioConfig;
import dev.fidelio.export.ExportProbe;
import dev.fidelio.storage.RecordingLibrary;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.option.KeybindsScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

public final class OptionsScreen extends Screen {
    // Kept between screen openings, because the test runs on its own thread.
    private static volatile String exportStatus = "Makes a 1 second 480p MP4 and times it.";
    private static volatile boolean exporting;
    private static final int NAV = 86;
    private static final int TOP = 30;
    private static final int ROW = 46;
    private static final int NAV_ROW = 20;
    private static final String[] CATEGORIES =
            {"General", "Recording", "Performance", "HUD", "Appearance", "Controls", "About"};

    private enum Kind { TOGGLE, CHOICE, SLIDER, ACTION, INFO }

    /** One setting. Values are read and written as ints; toggles use 0 and 1. */
    private static final class Row {
        final Kind kind;
        final String label;
        final String help;
        IntSupplier get;
        IntConsumer set;
        String[] names;
        Runnable action;
        int min;
        int max;
        float knob = -1;

        Row(Kind kind, String label, String help) {
            this.kind = kind;
            this.label = label;
            this.help = help;
        }
    }

    private final Screen parent;
    private final RecordingLibrary library;
    private final FidelioConfig config;
    private final List<Row> rows = new ArrayList<>();
    private int category;
    private int focus = -1;
    private int pressed = -1;
    private Row sliding;
    private double dragged;
    private double scroll;
    private String error = "";

    public OptionsScreen(Screen parent, RecordingLibrary library, FidelioConfig config) {
        super(Text.literal("Fidelio Options"));
        this.parent = parent;
        this.library = library;
        this.config = config;
    }

    private int panelWidth() {
        return Math.min(420, width - 16);
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private int contentLeft() {
        return left() + NAV + 6;
    }

    private int contentRight() {
        return left() + panelWidth() - 6;
    }

    private int bottom() {
        return height - 36;
    }

    @Override
    protected void init() {
        int buttonWidth = Math.min(100, (panelWidth() - NAV - 16) / 2);
        addDrawableChild(ButtonWidget.builder(Text.literal("Reset defaults"), b -> confirmReset())
                .dimensions(contentLeft(), height - 30, buttonWidth, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(contentRight() - buttonWidth, height - 30, buttonWidth, 20).build());
        buildRows();
    }

    private void toggle(String label, String help, IntSupplier get, IntConsumer set) {
        Row row = new Row(Kind.TOGGLE, label, help);
        row.get = get;
        row.set = set;
        row.max = 1;
        rows.add(row);
    }

    private void choice(Kind kind, String label, String help, String[] names, IntSupplier get, IntConsumer set) {
        Row row = new Row(kind, label, help);
        row.names = names;
        row.get = get;
        row.set = set;
        row.max = names.length - 1;
        rows.add(row);
    }

    private void buildRows() {
        rows.clear();
        focus = -1;
        switch (CATEGORIES[category]) {
            case "General" -> choice(Kind.CHOICE, "Sort recordings", "Order used in the recordings list.",
                    new String[]{"Date", "Size", "Length"}, () -> config.sort, v -> config.sort = v);
            case "Recording" -> {
                toggle("Auto record", "Start recording as soon as you join. Applies from your next join.",
                        () -> config.autoRecord ? 1 : 0, v -> config.autoRecord = v == 1);
                toggle("Chat messages", "Show start and save messages. Errors always show.",
                        () -> config.chatMessages ? 1 : 0, v -> config.chatMessages = v == 1);
            }
            case "Performance" -> choice(Kind.SLIDER, "Camera samples",
                    "Fewer samples make smaller files but choppier camera paths.",
                    new String[]{"20/s", "10/s", "5/s"},
                    () -> config.positionInterval == 4 ? 2 : config.positionInterval - 1,
                    v -> config.positionInterval = v == 2 ? 4 : v + 1);
            case "HUD" -> toggle("Recording timer", "Show the REC time above your hotbar.",
                    () -> config.recordingTimer ? 1 : 0, v -> config.recordingTimer = v == 1);
            case "Appearance" -> {
                choice(Kind.CHOICE, "Accent colour", "Highlight colour of Fidelio screens.",
                        Theme.NAMES, () -> config.accent, v -> config.accent = v);
                Row row = new Row(Kind.SLIDER, "Background", "How solid the Fidelio panels are.");
                row.min = 40;
                row.max = 100;
                row.get = () -> config.opacity;
                row.set = v -> config.opacity = v;
                rows.add(row);
            }
            case "Controls" -> {
                Row row = new Row(Kind.ACTION, "Key bindings", "Change the Stop recording key (F8 by default).");
                row.action = () -> client.setScreen(new KeybindsScreen(this, client.options));
                rows.add(row);
            }
            default -> {
                String version = FabricLoader.getInstance().getModContainer("fidelio")
                        .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?");
                rows.add(new Row(Kind.INFO, "Fidelio " + version, "Recording, management and basic playback."));
                String count;
                try {
                    count = Integer.toString(library.list().size());
                } catch (IOException e) {
                    count = "unknown";
                }
                rows.add(new Row(Kind.INFO, "Recordings: " + count, "Stored in fidelio/recordings."));
                rows.add(new Row(Kind.INFO, "Not built yet", "Replay editor and replay video export."));
                Row test = new Row(Kind.ACTION, "Export test", exportStatus);
                test.names = new String[]{"Run"};
                test.action = this::runExportTest;
                rows.add(test);
            }
        }
    }

    private void runExportTest() {
        if (exporting) return;
        exporting = true;
        exportStatus = "Encoding... please wait.";
        buildRows();
        java.nio.file.Path target = client.runDirectory.toPath().resolve("fidelio/exports/export-test.mp4");
        Thread worker = new Thread(() -> {
            try {
                ExportProbe.Result result = ExportProbe.run(target, frame ->
                        exportStatus = "Frame " + frame + " of " + ExportProbe.FRAMES);
                exportStatus = String.format(java.util.Locale.ROOT, "OK: %.1f s, %.1f frames/s. fidelio/exports",
                        result.millis() / 1000.0, result.framesPerSecond());
                org.slf4j.LoggerFactory.getLogger("Fidelio").info("Export test: {}", exportStatus);
            } catch (Throwable e) { // also out of memory, which must be reported
                exportStatus = "Failed: " + e.getClass().getSimpleName();
                org.slf4j.LoggerFactory.getLogger("Fidelio").error("Export test failed", e);
            } finally {
                exporting = false;
            }
        }, "Fidelio export test");
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
    }

    /** Shows the newest progress of a running test. */
    @Override
    public void tick() {
        if (!CATEGORIES[category].equals("About")) return;
        for (Row row : rows) {
            if (row.label.equals("Export test") && !row.help.equals(exportStatus)) {
                int keep = focus;
                buildRows();
                focus = keep;
                return;
            }
        }
    }

    private void save() {
        try {
            config.save();
            error = "";
        } catch (IOException e) {
            error = "Could not save settings";
        }
    }

    private void confirmReset() {
        client.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                config.reset();
                save();
            }
            client.setScreen(this);
        }, Text.literal("Reset all Fidelio settings?"), Text.literal("Your recordings are not affected.")));
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        int left = left();
        Theme.round(context, left - 1, 3, panelWidth() + 2, height - 6, Theme.accent(config));
        Theme.round(context, left, 4, panelWidth(), height - 8, Theme.background(config));
        context.fill(left + NAV, TOP, left + NAV + 1, height - 10, 0x60FFFFFF);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int accent = Theme.accent(config);
        int left = left();
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFE9D5FF);

        for (int i = 0; i < CATEGORIES.length; i++) {
            int y = TOP + i * NAV_ROW;
            if (i == category) {
                Theme.round(context, left + 4, y, NAV - 8, NAV_ROW - 2, 0x70000000 | accent & 0xFFFFFF);
                context.fill(left + 4, y + 3, left + 6, y + NAV_ROW - 5, accent);
            }
            context.drawTextWithShadow(textRenderer, CATEGORIES[i], left + 10, y + 5,
                    i == category ? 0xFFFFFFFF : 0xFFB8A9CC);
        }

        int x = contentLeft();
        int right = contentRight();
        context.enableScissor(x, TOP, right, bottom());
        for (int i = 0; i < rows.size(); i++) {
            int y = TOP + i * ROW - (int) scroll;
            if (y + ROW < TOP || y > bottom()) continue;
            drawRow(context, rows.get(i), x, y, right, i == focus, delta);
        }
        context.disableScissor();
        context.drawCenteredTextWithShadow(textRenderer, error, width / 2, height - 44, 0xFFF87171);
    }

    private void drawRow(DrawContext context, Row row, int x, int y, int right, boolean focused, float delta) {
        int accent = Theme.accent(config);
        Theme.round(context, x, y, right - x, ROW - 4, focused ? 0x50FFFFFF : 0x30FFFFFF);
        context.drawTextWithShadow(textRenderer, row.label, x + 6, y + 5, 0xFFFFFFFF);
        int controlWidth = row.kind == Kind.INFO ? 0 : 70;
        List<OrderedText> lines = textRenderer.wrapLines(Text.literal(row.help), right - x - controlWidth - 14);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            context.drawTextWithShadow(textRenderer, lines.get(i), x + 6, y + 18 + i * 10, 0xFFB8A9CC);
        }
        int cx = right - 70;
        int cy = y + 13;
        switch (row.kind) {
            case TOGGLE -> {
                float target = row.get.getAsInt();
                row.knob = row.knob < 0 ? target : row.knob + (target - row.knob) * Math.min(1, delta * 0.6f);
                Theme.round(context, cx + 30, cy + 2, 32, 14, row.get.getAsInt() == 1 ? accent : 0xFF4B4459);
                Theme.round(context, cx + 32 + Math.round(row.knob * 18), cy + 4, 10, 10, 0xFFFFFFFF);
            }
            case CHOICE, ACTION -> {
                Theme.round(context, cx, cy, 64, 18, 0xC0000000 | accent & 0xFFFFFF);
                String text = row.kind == Kind.ACTION ? row.names != null ? row.names[0] : "Open"
                        : row.names[row.get.getAsInt()];
                context.drawCenteredTextWithShadow(textRenderer, text, cx + 32, cy + 5, 0xFFFFFFFF);
            }
            case SLIDER -> {
                int value = row.get.getAsInt();
                int filled = 60 * (value - row.min) / (row.max - row.min);
                String text = row.names != null ? row.names[value] : value + "%";
                context.drawCenteredTextWithShadow(textRenderer, text, cx + 32, cy - 4, 0xFFFFFFFF);
                context.fill(cx + 2, cy + 11, cx + 62, cy + 14, 0xFF4B4459);
                context.fill(cx + 2, cy + 11, cx + 2 + filled, cy + 14, accent);
                Theme.round(context, cx + filled, cy + 8, 5, 9, 0xFFFFFFFF);
            }
            case INFO -> { }
        }
    }

    private void activate(Row row, int step) {
        if (row.kind == Kind.ACTION) {
            row.action.run();
        } else if (row.kind != Kind.INFO) {
            int size = row.max - row.min + 1;
            int amount = row.kind == Kind.SLIDER && row.names == null ? step * 5 : step;
            int next = row.get.getAsInt() + amount;
            next = row.kind == Kind.SLIDER
                    ? Math.max(row.min, Math.min(row.max, next))
                    : row.min + Math.floorMod(next - row.min, size);
            row.set.accept(next);
            save();
        }
    }

    private void slide(double mouseX) {
        double part = Math.max(0, Math.min(1, (mouseX - (contentRight() - 68)) / 60.0));
        sliding.set.accept(sliding.min + (int) Math.round(part * (sliding.max - sliding.min)));
    }

    private boolean inContent(double x, double y) {
        return x >= contentLeft() && x < contentRight() && y >= TOP && y < bottom();
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(scroll, rows.size() * ROW - (bottom() - TOP)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= left() && mouseX < left() + NAV && mouseY >= TOP) {
            int index = (int) ((mouseY - TOP) / NAV_ROW);
            if (index < CATEGORIES.length) {
                category = index;
                scroll = 0;
                buildRows();
                return true;
            }
        }
        if (button == 0 && inContent(mouseX, mouseY)) {
            int index = (int) ((mouseY - TOP + scroll) / ROW);
            if (index >= 0 && index < rows.size()) {
                pressed = index;
                dragged = 0;
                Row row = rows.get(index);
                if (row.kind == Kind.SLIDER && mouseX >= contentRight() - 72) {
                    sliding = row;
                    slide(mouseX);
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (sliding != null) {
            slide(mouseX);
            return true;
        }
        if (pressed >= 0) {
            dragged += Math.abs(deltaY);
            scroll -= deltaY;
            clampScroll();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (sliding != null) {
            sliding = null;
            pressed = -1;
            save();
            return true;
        }
        if (pressed >= 0) {
            int index = pressed;
            pressed = -1;
            // A tap changes the setting; a swipe only scrolls.
            if (dragged < 4 && index < rows.size() && inContent(mouseX, mouseY)
                    && rows.get(index).kind != Kind.SLIDER) {
                activate(rows.get(index), 1);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll -= vertical * ROW / 2;
        clampScroll();
        return true;
    }

    /** Arrows choose and change settings, Enter activates, Page Up/Down switch category. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 266 || keyCode == 267) { // page up, page down
            category = Math.floorMod(category + (keyCode == 266 ? -1 : 1), CATEGORIES.length);
            scroll = 0;
            buildRows();
            return true;
        }
        if (getFocused() == null && !rows.isEmpty()) {
            if (keyCode == 264 || keyCode == 265) { // down, up
                focus = Math.floorMod(focus + (keyCode == 264 ? 1 : focus < 0 ? 0 : -1), rows.size());
                scroll = focus * ROW;
                clampScroll();
                return true;
            }
            if (focus >= 0 && (keyCode == 262 || keyCode == 263 || keyCode == 257)) { // right, left, enter
                activate(rows.get(focus), keyCode == 263 ? -1 : 1);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        save();
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }
}

package dev.fidelio.view;

import io.netty.buffer.Unpooled;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.util.Hand;
import net.minecraft.world.GameMode;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/** Puts the recorded view back onto the replay player and draws open inventories. */
public final class ViewReplay {
    private record Item(int x, int y, ItemStack stack) {}

    private record Gui(int width, int height, String title, List<Item> slots, ItemStack carried) {}

    private final ItemStack[] items = new ItemStack[41];
    private final Deque<byte[]> itemChanges = new ArrayDeque<>();
    private byte[] state;
    private byte[] guiData;
    private Gui gui;
    private Hand swing;
    private int cursorX;
    private int cursorY;
    private boolean failed;

    // The viewer's own settings, put back when the replay ends.
    private final boolean viewerHud = MinecraftClient.getInstance().options.hudHidden;
    private final Perspective viewerPerspective = MinecraftClient.getInstance().options.getPerspective();

    public void reset() {
        Arrays.fill(items, null);
        itemChanges.clear();
        state = null;
        guiData = null;
        gui = null;
        swing = null;
    }

    public void restore() {
        MinecraftClient client = MinecraftClient.getInstance();
        client.options.hudHidden = viewerHud;
        client.options.setPerspective(viewerPerspective);
    }

    public void accept(int type, byte[] data) {
        switch (type) {
            case ViewFrames.SWING -> swing = data[0] == 1 ? Hand.OFF_HAND : Hand.MAIN_HAND;
            case ViewFrames.STATE -> state = data;
            case ViewFrames.ITEMS -> itemChanges.add(data);
            case ViewFrames.GUI -> {
                guiData = data;
                if (data[0] == 0) gui = null;
            }
            case ViewFrames.CURSOR -> {
                ByteBuffer cursor = ByteBuffer.wrap(data);
                cursorX = cursor.getShort();
                cursorY = cursor.getShort();
            }
            default -> { }
        }
    }

    /** Called once per tick, after the recorded packets so that recorded state wins. */
    public void apply(MinecraftClient client, boolean catchingUp) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) return;
        try {
            while (!itemChanges.isEmpty()) decodeItems(client, itemChanges.poll());
            if (guiData != null && guiData[0] != 0) gui = decodeGui(client, guiData);
            guiData = null;
            PlayerInventory inventory = player.getInventory();
            for (int i = 0; i < items.length; i++) {
                if (items[i] != null && !ItemStack.areEqual(inventory.getStack(i), items[i])) {
                    inventory.setStack(i, items[i].copy());
                }
            }
            if (state != null) applyState(client, player);
            if (swing != null && !catchingUp) player.swingHand(swing);
            swing = null;
        } catch (RuntimeException e) {
            if (!failed) LoggerFactory.getLogger("Fidelio").error("Could not restore the recorded view", e);
            failed = true;
        }
    }

    private void applyState(MinecraftClient client, ClientPlayerEntity player) {
        GameMode mode = GameMode.values()[state[0]];
        if (client.interactionManager.getCurrentGameMode() != mode) client.interactionManager.setGameMode(mode);
        player.getInventory().setSelectedSlot(state[1]);
        client.options.hudHidden = (state[2] & ViewFrames.HUD_HIDDEN) != 0;
        Perspective perspective = Perspective.values()[state[3]];
        if (client.options.getPerspective() != perspective) client.options.setPerspective(perspective);
        boolean using = (state[2] & ViewFrames.USING_ITEM) != 0;
        if (using && !player.isUsingItem()) {
            player.setCurrentHand((state[2] & ViewFrames.OFF_HAND) != 0 ? Hand.OFF_HAND : Hand.MAIN_HAND);
        } else if (!using && player.isUsingItem()) {
            player.clearActiveItem();
        }
    }

    private void decodeItems(MinecraftClient client, byte[] data) {
        RegistryByteBuf in = new RegistryByteBuf(Unpooled.wrappedBuffer(data), client.world.getRegistryManager());
        for (int count = in.readByte(); count > 0; count--) {
            int slot = in.readByte();
            items[slot] = ItemStack.OPTIONAL_PACKET_CODEC.decode(in);
        }
    }

    private Gui decodeGui(MinecraftClient client, byte[] data) {
        RegistryByteBuf in = new RegistryByteBuf(Unpooled.wrappedBuffer(data), client.world.getRegistryManager());
        in.readBoolean();
        int width = in.readShort();
        int height = in.readShort();
        String title = in.readString();
        List<Item> slots = new ArrayList<>();
        for (int count = in.readShort(); count > 0; count--) {
            slots.add(new Item(in.readShort(), in.readShort(), ItemStack.OPTIONAL_PACKET_CODEC.decode(in)));
        }
        return new Gui(width, height, title, slots, ItemStack.OPTIONAL_PACKET_CODEC.decode(in));
    }

    /** A plain inventory panel with the recorded slot positions, items and cursor. */
    public void draw(DrawContext context) {
        if (gui == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        int left = (client.getWindow().getScaledWidth() - gui.width()) / 2;
        int top = (client.getWindow().getScaledHeight() - gui.height()) / 2;
        context.fill(left, top, left + gui.width(), top + gui.height(), 0xF0C6C6C6);
        context.drawBorder(left, top, gui.width(), gui.height(), 0xFF000000);
        context.drawText(client.textRenderer, gui.title(), left + 8, top + 5, 0xFF404040, false);
        for (Item slot : gui.slots()) {
            int x = left + slot.x();
            int y = top + slot.y();
            context.fill(x - 1, y - 1, x + 17, y + 17, 0xFF8B8B8B);
            boolean hovered = cursorX >= slot.x() && cursorX < slot.x() + 16
                    && cursorY >= slot.y() && cursorY < slot.y() + 16;
            context.drawItem(slot.stack(), x, y);
            context.drawStackOverlay(client.textRenderer, slot.stack(), x, y);
            if (hovered) context.fill(x, y, x + 16, y + 16, 0x60FFFFFF);
        }
        int x = left + cursorX;
        int y = top + cursorY;
        context.getMatrices().push();
        context.getMatrices().translate(0, 0, 300); // above the slot items
        if (!gui.carried().isEmpty()) {
            context.drawItem(gui.carried(), x - 8, y - 8);
            context.drawStackOverlay(client.textRenderer, gui.carried(), x - 8, y - 8);
        }
        context.getMatrices().translate(0, 0, 100);
        for (int row = 0; row < 9; row++) { // arrow pointer
            int length = row < 7 ? row + 1 : 3;
            context.fill(x, y + row, x + length + 1, y + row + 1, 0xFF000000);
            if (length > 1) context.fill(x + 1, y + row, x + length, y + row + 1, 0xFFFFFFFF);
        }
        context.getMatrices().pop();
    }
}

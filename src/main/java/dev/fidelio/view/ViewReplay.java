package dev.fidelio.view;

import dev.fidelio.mixin.LivingEntityAccessor;
import io.netty.buffer.Unpooled;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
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
    private AnimState anim;
    private boolean freshAnim;
    private int seenAttacks;
    private BlockPos breaking;
    private boolean updatingLimbs;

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
        anim = null;
        freshAnim = false;
        seenAttacks = 0;
        breaking = null;
    }

    /** True once the recording has supplied full animation data. */
    public boolean animated() {
        return anim != null;
    }

    public boolean updatingLimbs() {
        return updatingLimbs;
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
            case ViewFrames.ANIM -> {
                AnimState decoded = AnimState.decode(data);
                if (decoded != null) {
                    anim = decoded;
                    freshAnim = true;
                }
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
            if (anim != null) animate(client, player, catchingUp);
            else if (swing != null && !catchingUp) player.swingHand(swing);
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
        if (anim != null) return; // item use comes from the animation data
        if (using && !player.isUsingItem()) {
            player.setCurrentHand((state[2] & ViewFrames.OFF_HAND) != 0 ? Hand.OFF_HAND : Hand.MAIN_HAND);
        } else if (!using && player.isUsingItem()) {
            player.clearActiveItem();
        }
    }

    /** Sets the state; Minecraft's own renderer and animation code do the rest. */
    private void animate(MinecraftClient client, ClientPlayerEntity player, boolean catchingUp) {
        // A plain input does nothing, so the viewer's keys cannot move or crouch the player.
        if (player.input.getClass() != Input.class) player.input = new Input();
        boolean sneaking = anim.has(AnimState.SNEAK);
        player.input.playerInput = new PlayerInput(false, false, false, false, false, sneaking,
                anim.has(AnimState.SPRINT));
        player.getAbilities().flying = anim.has(AnimState.FLYING);
        player.setOnGround(anim.has(AnimState.ON_GROUND));
        player.setSneaking(sneaking);
        player.setSprinting(anim.has(AnimState.SPRINT));
        player.setSwimming(anim.has(AnimState.SWIM));
        player.setPose(EntityPose.values()[anim.pose()]);
        // Turn the short way round.
        float turn = ((anim.bodyYaw() - player.bodyYaw) % 360 + 540) % 360 - 180;
        player.setBodyYaw(player.bodyYaw + turn);
        turn = ((anim.headYaw() - player.headYaw) % 360 + 540) % 360 - 180;
        player.setHeadYaw(player.headYaw + turn);

        if (freshAnim) {
            // Between new states Minecraft advances these by itself.
            player.handSwinging = anim.has(AnimState.SWINGING);
            player.handSwingTicks = anim.swingTicks();
            if (player.handSwinging) {
                player.preferredHand = anim.has(AnimState.SWING_OFF_HAND) ? Hand.OFF_HAND : Hand.MAIN_HAND;
            }
            if (anim.has(AnimState.USING)) {
                Hand hand = anim.has(AnimState.USE_OFF_HAND) ? Hand.OFF_HAND : Hand.MAIN_HAND;
                if (!player.isUsingItem()) player.setCurrentHand(hand);
                if (player.isUsingItem()) {
                    ((LivingEntityAccessor) player).fidelio$setItemUseTimeLeft(
                            player.getActiveItem().getMaxUseTime(player) - anim.useTicks());
                }
            } else if (player.isUsingItem()) {
                player.clearActiveItem();
            }
        }
        freshAnim = false;

        if (anim.attacks() != seenAttacks) {
            seenAttacks = anim.attacks();
            if (!catchingUp) player.resetLastAttackedTicks();
        }

        BlockPos target = anim.breakStage() >= 0 ? BlockPos.fromLong(anim.breakPos()) : null;
        if (breaking != null && !breaking.equals(target)) {
            client.world.setBlockBreakingInfo(player.getId(), breaking, -1);
        }
        breaking = target;
        if (target != null) client.world.setBlockBreakingInfo(player.getId(), target, anim.breakStage());

        if (!catchingUp) {
            updatingLimbs = true;
            ((LivingEntityAccessor) player).fidelio$updateLimbs(false);
            updatingLimbs = false;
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

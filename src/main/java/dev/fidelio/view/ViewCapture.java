package dev.fidelio.view;

import dev.fidelio.capture.Recorder;
import dev.fidelio.mixin.HandledScreenAccessor;
import dev.fidelio.mixin.InteractionManagerAccessor;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Samples the player's own view once per tick and records only what changed. */
public final class ViewCapture {
    private static final int SLOTS = 41; // hotbar, inventory, armour, off hand

    private Object owner;
    private byte[] state;
    private final ItemStack[] items = new ItemStack[SLOTS];
    private boolean swinging;
    private int swingTicks;
    private HandledScreen<?> screen;
    private final List<ItemStack> guiItems = new ArrayList<>();
    private final List<Integer> guiLayout = new ArrayList<>();
    private int cursorX;
    private int cursorY;
    private boolean failed;
    private AnimState anim;
    private float cooldown;
    private int attacks;

    public void tick(MinecraftClient client, Recorder recorder, Object source) {
        if (source != owner) reset(source);
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) return;
        try {
            state(client, player, recorder);
            swing(player, recorder);
            inventory(client, player, recorder);
            gui(client, recorder);
            animation(client, player, recorder);
        } catch (RuntimeException e) {
            // Never crash the game over a missing detail.
            if (!failed) LoggerFactory.getLogger("Fidelio").error("Could not record the player's view", e);
            failed = true;
        }
    }

    private void reset(Object source) {
        owner = source;
        state = null;
        Arrays.fill(items, null);
        swinging = false;
        screen = null;
        failed = false;
        anim = null;
        cooldown = 0;
        attacks = 0;
    }

    private void animation(MinecraftClient client, ClientPlayerEntity player, Recorder recorder) {
        // The cooldown drops when an attack is made; it drives the dip of the held item.
        float charge = player.getAttackCooldownProgress(0);
        if (charge < cooldown - 0.01f) attacks++;
        cooldown = charge;

        int flags = (player.isOnGround() ? AnimState.ON_GROUND : 0)
                | (player.isSneaking() ? AnimState.SNEAK : 0)
                | (player.isSprinting() ? AnimState.SPRINT : 0)
                | (player.isSwimming() ? AnimState.SWIM : 0)
                | (player.handSwinging ? AnimState.SWINGING : 0)
                | (player.preferredHand == Hand.OFF_HAND ? AnimState.SWING_OFF_HAND : 0)
                | (player.isUsingItem() ? AnimState.USING : 0)
                | (player.isUsingItem() && player.getActiveHand() == Hand.OFF_HAND ? AnimState.USE_OFF_HAND : 0)
                | (player.getAbilities().flying ? AnimState.FLYING : 0);
        int stage = client.interactionManager.getBlockBreakingProgress();
        BlockPos pos = ((InteractionManagerAccessor) client.interactionManager).fidelio$breakingPos();
        AnimState now = new AnimState(flags, player.getPose().ordinal(),
                player.handSwinging ? player.handSwingTicks : 0,
                player.isUsingItem() ? Math.min(player.getItemUseTime(), Short.MAX_VALUE) : 0,
                player.bodyYaw, player.headYaw, (byte) attacks, stage,
                stage >= 0 && pos != null ? pos.asLong() : 0);
        if (!now.equals(anim)) {
            anim = now;
            recorder.write(owner, ViewFrames.ANIM, now.encode());
        }
    }

    private void state(MinecraftClient client, ClientPlayerEntity player, Recorder recorder) {
        int flags = (client.options.hudHidden ? ViewFrames.HUD_HIDDEN : 0)
                | (player.isUsingItem() ? ViewFrames.USING_ITEM : 0)
                | (player.isUsingItem() && player.getActiveHand() == Hand.OFF_HAND ? ViewFrames.OFF_HAND : 0);
        byte[] now = {
                (byte) client.interactionManager.getCurrentGameMode().ordinal(),
                (byte) player.getInventory().getSelectedSlot(),
                (byte) flags,
                (byte) client.options.getPerspective().ordinal()};
        if (!Arrays.equals(now, state)) {
            state = now;
            recorder.write(owner, ViewFrames.STATE, now);
        }
    }

    private void swing(ClientPlayerEntity player, Recorder recorder) {
        boolean now = player.handSwinging;
        if (now && (!swinging || player.handSwingTicks < swingTicks)) {
            recorder.write(owner, ViewFrames.SWING,
                    new byte[]{(byte) (player.preferredHand == Hand.OFF_HAND ? 1 : 0)});
        }
        swinging = now;
        swingTicks = player.handSwingTicks;
    }

    private void inventory(MinecraftClient client, ClientPlayerEntity player, Recorder recorder) {
        PlayerInventory inventory = player.getInventory();
        int changed = 0;
        for (int i = 0; i < SLOTS; i++) {
            if (items[i] == null || !ItemStack.areEqual(items[i], inventory.getStack(i))) changed++;
        }
        if (changed == 0) return;
        RegistryByteBuf out = new RegistryByteBuf(Unpooled.buffer(), client.world.getRegistryManager());
        out.writeByte(changed);
        for (int i = 0; i < SLOTS; i++) {
            ItemStack stack = inventory.getStack(i);
            if (items[i] != null && ItemStack.areEqual(items[i], stack)) continue;
            out.writeByte(i);
            ItemStack.OPTIONAL_PACKET_CODEC.encode(out, stack);
            items[i] = stack.copy();
        }
        recorder.write(owner, ViewFrames.ITEMS, ByteBufUtil.getBytes(out));
        out.release();
    }

    private void gui(MinecraftClient client, Recorder recorder) {
        if (!(client.currentScreen instanceof HandledScreen<?> open)) {
            if (screen != null) recorder.write(owner, ViewFrames.GUI, new byte[]{0});
            screen = null;
            return;
        }
        HandledScreenAccessor panel = (HandledScreenAccessor) open;
        ScreenHandler handler = open.getScreenHandler();
        List<ItemStack> now = new ArrayList<>(handler.slots.size() + 1);
        List<Integer> layout = new ArrayList<>(handler.slots.size() * 2 + 2);
        layout.add(panel.fidelio$width());
        layout.add(panel.fidelio$height());
        for (Slot slot : handler.slots) {
            now.add(slot.getStack());
            layout.add(slot.x);
            layout.add(slot.y);
        }
        now.add(handler.getCursorStack());
        boolean opened = open != screen;
        boolean changed = opened || !layout.equals(guiLayout) || now.size() != guiItems.size();
        for (int i = 0; !changed && i < now.size(); i++) {
            changed = !ItemStack.areEqual(now.get(i), guiItems.get(i));
        }
        if (changed) {
            screen = open;
            guiLayout.clear();
            guiLayout.addAll(layout);
            guiItems.clear();
            for (ItemStack stack : now) guiItems.add(stack.copy());
            RegistryByteBuf out = new RegistryByteBuf(Unpooled.buffer(), client.world.getRegistryManager());
            out.writeBoolean(true);
            out.writeShort(panel.fidelio$width());
            out.writeShort(panel.fidelio$height());
            out.writeString(open.getTitle().getString());
            out.writeShort(handler.slots.size());
            for (Slot slot : handler.slots) {
                out.writeShort(slot.x);
                out.writeShort(slot.y);
                ItemStack.OPTIONAL_PACKET_CODEC.encode(out, slot.getStack());
            }
            ItemStack.OPTIONAL_PACKET_CODEC.encode(out, handler.getCursorStack());
            recorder.write(owner, ViewFrames.GUI, ByteBufUtil.getBytes(out));
            out.release();
        }
        int x = (int) (client.mouse.getX() * client.getWindow().getScaledWidth() / client.getWindow().getWidth())
                - panel.fidelio$x();
        int y = (int) (client.mouse.getY() * client.getWindow().getScaledHeight() / client.getWindow().getHeight())
                - panel.fidelio$y();
        if (opened || x != cursorX || y != cursorY) {
            cursorX = x;
            cursorY = y;
            recorder.write(owner, ViewFrames.CURSOR,
                    ByteBuffer.allocate(4).putShort((short) x).putShort((short) y).array());
        }
    }
}

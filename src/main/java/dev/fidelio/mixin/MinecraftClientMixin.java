package dev.fidelio.mixin;

import dev.fidelio.replay.Replays;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The viewer must not attack, use items or change slots inside a replay. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "handleInputEvents", at = @At("HEAD"), cancellable = true)
    private void fidelio$ignoreInputInReplay(CallbackInfo info) {
        if (Replays.active()) info.cancel();
    }

    /** Runs the whole game at the replay speed, so every animation follows the timeline. */
    @Inject(method = "getTargetMillisPerTick", at = @At("RETURN"), cancellable = true)
    private void fidelio$replaySpeed(float millis, CallbackInfoReturnable<Float> info) {
        if (Replays.active()) info.setReturnValue(Replays.tickMillis(info.getReturnValueF()));
    }
}

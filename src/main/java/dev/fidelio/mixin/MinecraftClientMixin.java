package dev.fidelio.mixin;

import dev.fidelio.replay.Replays;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The viewer must not attack, use items or change slots inside a replay. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "handleInputEvents", at = @At("HEAD"), cancellable = true)
    private void fidelio$ignoreInputInReplay(CallbackInfo info) {
        if (Replays.active()) info.cancel();
    }
}

package dev.fidelio.mixin;

import dev.fidelio.replay.Replays;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The world is covered while a replay seeks, so drawing it would only slow the seek. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "renderWorld", at = @At("HEAD"), cancellable = true)
    private void fidelio$skipWhileSeeking(RenderTickCounter counter, CallbackInfo info) {
        if (Replays.seeking()) info.cancel();
    }
}

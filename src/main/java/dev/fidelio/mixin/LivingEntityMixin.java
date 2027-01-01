package dev.fidelio.mixin;

import dev.fidelio.replay.Replays;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The replay player is placed, not walked, so vanilla sees no movement and the legs stay
 * still. Fidelio updates the limbs itself after placing the player.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @Inject(method = "updateLimbs(Z)V", at = @At("HEAD"), cancellable = true)
    private void fidelio$limbsFromRecording(boolean flutter, CallbackInfo info) {
        if (Replays.blocksLimbUpdate(this)) info.cancel();
    }
}

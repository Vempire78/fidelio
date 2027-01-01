package dev.fidelio.mixin;

import dev.fidelio.replay.Replays;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In a replay the pose (standing, crouching, swimming) comes from the recording. */
@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {
    @Inject(method = "updatePose", at = @At("HEAD"), cancellable = true)
    private void fidelio$poseFromRecording(CallbackInfo info) {
        if (Replays.animates(this)) info.cancel();
    }
}

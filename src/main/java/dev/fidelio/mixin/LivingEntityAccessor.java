package dev.fidelio.mixin;

import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {
    @Accessor("itemUseTimeLeft")
    void fidelio$setItemUseTimeLeft(int ticks);

    @Invoker("updateLimbs")
    void fidelio$updateLimbs(boolean flutter);
}

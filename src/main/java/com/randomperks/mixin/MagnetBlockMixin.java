package com.randomperks.mixin;

import com.randomperks.game.MagnetService;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockEntity.class)
public abstract class MagnetBlockMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void randomperks$held(CallbackInfo ci) {
        if (MagnetService.held((FallingBlockEntity)(Object)this)) ci.cancel();
    }
}

package com.randomperks.mixin;

import com.randomperks.game.TemporaryTerrain;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThrowableProjectile.class)
public abstract class SnowSurfaceMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void randomperks$ice(CallbackInfo ci) {
        if ((Object)this instanceof Snowball snow && TemporaryTerrain.freezeSurface(snow)) ci.cancel();
    }
}

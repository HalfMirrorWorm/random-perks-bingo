package com.randomperks.mixin;

import com.randomperks.game.PortalService;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileDeflection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Projectile.class)
public abstract class PortalProjectileMixin {
    @Inject(method = "hitTargetOrDeflectSelf", at = @At("HEAD"), cancellable = true)
    private void randomperks$gate(HitResult hit, CallbackInfoReturnable<ProjectileDeflection> cir) {
        if (hit instanceof BlockHitResult block && PortalService.projectile((Projectile)(Object)this, block))
            cir.setReturnValue(ProjectileDeflection.NONE);
    }
}

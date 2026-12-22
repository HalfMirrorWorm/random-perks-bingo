package com.randomperks.mixin;

import com.randomperks.game.CombatSkills;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Projectile.class)
public abstract class RicochetMixin {
    @Inject(method = "onHit", at = @At("HEAD"))
    private void randomperks$bounce(HitResult hit, CallbackInfo ci) {
        if (hit instanceof EntityHitResult entity && entity.getEntity() instanceof LivingEntity target)
            CombatSkills.bounce((Projectile)(Object)this, target);
    }
}

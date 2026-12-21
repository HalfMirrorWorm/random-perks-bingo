package com.randomperks.mixin;

import com.randomperks.game.FlyingCatService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FireworkRocketEntity.class)
public abstract class FlyingCatRocketMixin {
    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void randomperks$checkRider(CallbackInfo ci) {
        var rocket = (FireworkRocketEntity) (Object) this;
        if (rocket.level().isClientSide() || !rocket.entityTags().contains(FlyingCatService.ROCKET_TAG)) return;
        if (!FlyingCatService.canContinue(rocket)) {
            rocket.discard();
            ci.cancel();
        }
    }

    // 保留原版烟花星的颜色和形状，只跳过载人火箭的爆炸伤害。
    @Inject(method = "dealExplosionDamage(Lnet/minecraft/server/level/ServerLevel;)V", at = @At("HEAD"), cancellable = true)
    private void randomperks$protectPassengers(ServerLevel level, CallbackInfo ci) {
        if (((FireworkRocketEntity) (Object) this).entityTags().contains(FlyingCatService.ROCKET_TAG)) ci.cancel();
    }
}
